package com.neptune.auth.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Additive MySQL upgrade for existing installations; never resets accounts or overwrites settings. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClientAccessSchemaInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ClientAccessSchemaInitializer.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ClientAccessSchemaInitializer(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }
    @Override
    public void run(ApplicationArguments args) {
        addColumn("disabled_by_agent_id", "BIGINT NULL");
        addColumn("disabled_by_admin_id", "BIGINT NULL");
        addColumn("login_guard_locked", "TINYINT NOT NULL DEFAULT 0");
        addColumn("login_guard_reason", "VARCHAR(255) NULL");
        addColumn("login_guard_by", "VARCHAR(32) NULL");
        addColumn("login_guard_reset_at", "DATETIME(6) NULL");
        addColumnOn("agent_card_type", "duration_hours", "INT NOT NULL DEFAULT 0");
        addColumnOn("agent_card_type", "once_per_machine", "TINYINT NOT NULL DEFAULT 0");
        addColumnOn("agent_card", "duration_hours", "INT NOT NULL DEFAULT 0");
        addColumnOn("agent_generate_batch", "hours_each", "INT NOT NULL DEFAULT 0");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_trial_grant (
                    hwid VARCHAR(128) NOT NULL PRIMARY KEY,
                    user_id BIGINT NOT NULL UNIQUE,
                    expire_at DATETIME(6) NOT NULL,
                    created_at DATETIME(6) NOT NULL
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_login_guard_event (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    card_id BIGINT NOT NULL,
                    logged_at DATETIME(6) NOT NULL,
                    KEY idx_guard_card_time(card_id,logged_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_login_guard_lock (
                    user_id BIGINT NOT NULL,
                    card_id BIGINT NOT NULL,
                    created_at DATETIME(6) NOT NULL,
                    PRIMARY KEY(user_id,card_id),
                    KEY idx_guard_lock_card(card_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_login_guard_audit (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    card_id BIGINT NOT NULL,
                    user_id BIGINT NULL,
                    action VARCHAR(32) NOT NULL,
                    actor VARCHAR(80) NOT NULL,
                    reason VARCHAR(255) NULL,
                    created_at DATETIME(6) NOT NULL,
                    KEY idx_guard_audit_card(card_id,created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_manual_card_lock (
                    user_id BIGINT NOT NULL,
                    card_id BIGINT NOT NULL,
                    created_at DATETIME(6) NOT NULL,
                    PRIMARY KEY(user_id,card_id),
                    KEY idx_manual_lock_card(card_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS kernel_layout (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    guid CHAR(32) NOT NULL,
                    image_age INT NOT NULL,
                    pdb_name VARCHAR(32) NOT NULL DEFAULT 'ntkrnlmp.pdb',
                    eprocess_size INT NOT NULL,
                    pid INT NOT NULL,
                    vm INT NOT NULL,
                    section_base INT NOT NULL,
                    create_time INT NOT NULL,
                    full_size INT NOT NULL DEFAULT 0,
                    instance INT NOT NULL DEFAULT 0,
                    instance_size INT NOT NULL DEFAULT 0,
                    working_set INT NOT NULL,
                    working_set_width INT NOT NULL DEFAULT 0,
                    support_kind VARCHAR(16) NOT NULL DEFAULT 'full',
                    enabled TINYINT NOT NULL DEFAULT 1,
                    created_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL,
                    UNIQUE KEY uk_kernel_layout_guid_age (guid, image_age)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        seedKernelLayouts();
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_integrity_policy (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    file_name VARCHAR(128) NOT NULL,
                    mode VARCHAR(16) NOT NULL DEFAULT 'report',
                    allow_unknown TINYINT NOT NULL DEFAULT 1,
                    hashes TEXT NULL,
                    note VARCHAR(255) NULL,
                    enabled TINYINT NOT NULL DEFAULT 1,
                    updated_by VARCHAR(64) NULL,
                    created_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL,
                    UNIQUE KEY uk_integrity_policy_file (file_name)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_integrity_log (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NULL,
                    session_id VARCHAR(128) NULL,
                    hwid VARCHAR(128) NULL,
                    file_name VARCHAR(128) NOT NULL,
                    found_hash VARCHAR(64) NULL,
                    kind VARCHAR(32) NOT NULL,
                    detail VARCHAR(512) NULL,
                    proof_ok TINYINT NOT NULL DEFAULT 1,
                    ip VARCHAR(64) NULL,
                    created_at DATETIME(6) NOT NULL,
                    KEY idx_integrity_log_user (user_id, created_at),
                    KEY idx_integrity_log_file (file_name, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        seedIntegrityPolicies();
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_env_rule (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    match_type VARCHAR(24) NOT NULL,
                    pattern VARCHAR(128) NOT NULL,
                    label VARCHAR(128) NULL,
                    enabled TINYINT NOT NULL DEFAULT 1,
                    auto_delete TINYINT NOT NULL DEFAULT 0,
                    note VARCHAR(255) NULL,
                    created_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL,
                    UNIQUE KEY uk_env_rule_type_pattern (match_type, pattern)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_env_report (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NULL,
                    session_id VARCHAR(128) NULL,
                    username VARCHAR(64) NULL,
                    hwid VARCHAR(128) NULL,
                    ip VARCHAR(64) NULL,
                    items MEDIUMTEXT NULL,
                    items_sha CHAR(64) NULL,
                    hit_count INT NOT NULL DEFAULT 0,
                    banned TINYINT NOT NULL DEFAULT 0,
                    whitelisted TINYINT NOT NULL DEFAULT 0,
                    proof_ok TINYINT NOT NULL DEFAULT 1,
                    self_sha256 CHAR(64) NULL,
                    delete_receipt MEDIUMTEXT NULL,
                    created_at DATETIME(6) NOT NULL,
                    KEY idx_env_report_user (user_id, created_at),
                    KEY idx_env_report_hwid (hwid, created_at),
                    KEY idx_env_report_sha (user_id, hwid, items_sha, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_env_whitelist (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    hwid VARCHAR(128) NOT NULL,
                    rule_id BIGINT NULL,
                    rule_type VARCHAR(24) NOT NULL DEFAULT '',
                    rule_pattern VARCHAR(128) NOT NULL DEFAULT '',
                    note VARCHAR(255) NULL,
                    created_by VARCHAR(64) NULL,
                    created_at DATETIME(6) NOT NULL,
                    UNIQUE KEY uk_env_whitelist_scope (hwid, rule_type, rule_pattern)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        addColumnOn("client_env_whitelist", "rule_id", "BIGINT NULL");
        addColumnOn("client_env_whitelist", "rule_type", "VARCHAR(24) NOT NULL DEFAULT ''");
        addColumnOn("client_env_whitelist", "rule_pattern", "VARCHAR(128) NOT NULL DEFAULT ''");
        addColumnOn("client_env_report", "exempt_hits", "INT NOT NULL DEFAULT 0");
        ensureEnvWhitelistScopeIndex();
        addColumnOn("client_session", "env_report_at", "DATETIME(6) NULL");
        seedEnvRules();
        seed("client.env_guard_enabled", "1", "环境检测总开关（关=不扫描不封）");
        seed("client.env_guard_auto_ban", "1", "环境检测命中即封账号");
        seed("client.env_guard_missing_ban", "0", "环境检测连续缺报自动封账号");
        jdbc.update("""
                INSERT IGNORE INTO client_manual_card_lock(user_id,card_id,created_at)
                SELECT u.id,c.id,CURRENT_TIMESTAMP(6)
                FROM agent_card c JOIN client_user u
                  ON c.user_id=u.id OR (c.user_id IS NULL AND c.machine_code=u.machine_code AND c.machine_code<>'')
                WHERE c.deleted=0 AND u.deleted=0 AND c.status='disabled'
                  AND c.disabled_by='agent-ban' AND COALESCE(c.login_guard_locked,0)=0
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS agent_login_failure_guard (
                    agent_id BIGINT NOT NULL PRIMARY KEY,
                    failure_1_at DATETIME(6) NULL,
                    failure_2_at DATETIME(6) NULL,
                    failure_3_at DATETIME(6) NULL,
                    failure_4_at DATETIME(6) NULL,
                    failure_5_at DATETIME(6) NULL,
                    frozen_at DATETIME(6) NULL,
                    updated_at DATETIME(6) NOT NULL,
                    KEY idx_agent_login_guard_frozen(frozen_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        seed("auth_trial_enabled","false","启用设备一次性试用");
        seed("auth_trial_minutes","30","试用时长（分钟，1-1440）");
        seed("auth_login_guard_enabled","false","启用每小时登录频率封卡");
        seed("auth_login_guard_max_per_hour","10","每张卡滚动一小时最大登录次数（1-10000）");
        seed("security_client_hash_enforce","0","客户端发布包哈希校验");
        seed("security_agent_2fa_required","0","强制所有代理开启二次验证");
        seed("security_admin_2fa_required","0","强制超管开启二次验证");
        seed("security_agent_login_max_fail","5","单账号登录失败阈值（窗口内次数）");
        seed("security_agent_login_window_seconds","600","登录失败统计窗口（秒）");
        seed("security_agent_login_lock_minutes","60","达到阈值后锁定分钟数");
        seed("security_admin_login_max_fail","5","管理员登录失败阈值（窗口内次数）");
        seed("security_admin_login_window_seconds","600","管理员登录失败统计窗口（秒）");
        seed("security_admin_login_lock_minutes","30","管理员达到阈值后锁定分钟数");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS account_login_attempt (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    account_type VARCHAR(16) NOT NULL,
                    account_id BIGINT NOT NULL,
                    success TINYINT NOT NULL DEFAULT 0,
                    created_at DATETIME NOT NULL,
                    KEY idx_attempt_account (account_type, account_id, created_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS account_login_lock (
                    account_type VARCHAR(16) NOT NULL,
                    account_id BIGINT NOT NULL,
                    locked_until DATETIME NOT NULL,
                    lock_count INT NOT NULL DEFAULT 1,
                    updated_at DATETIME NOT NULL,
                    PRIMARY KEY (account_type, account_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS account_2fa (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    account_type VARCHAR(16) NOT NULL,
                    account_id BIGINT NOT NULL,
                    secret_enc VARCHAR(255) NOT NULL,
                    enabled TINYINT NOT NULL DEFAULT 0,
                    last_used_step BIGINT NOT NULL DEFAULT -1,
                    recovery_codes TEXT NULL,
                    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                    UNIQUE KEY uk_account (account_type, account_id)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS card_type_machine_lock (
                    card_type_id BIGINT NOT NULL,
                    machine_code VARCHAR(128) NOT NULL,
                    card_id BIGINT NULL,
                    user_id BIGINT NULL,
                    created_at DATETIME(6) NOT NULL,
                    PRIMARY KEY (card_type_id, machine_code)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        seed("profile_lease_image_timestamp","0x6B1FC8C3","Profile 租约-游戏镜像时间戳");
        seed("profile_lease_image_size","0x1DC47000","Profile 租约-游戏镜像大小");
        seed("profile_lease_u_world","0x15E70B58","Profile 租约-UWorld 偏移");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS client_online_sample (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    sampled_at DATETIME NOT NULL,
                    online_users INT NOT NULL DEFAULT 0,
                    online_sessions INT NOT NULL DEFAULT 0,
                    source VARCHAR(16) NOT NULL DEFAULT 'sample',
                    KEY idx_online_sample_time (sampled_at)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        cleanupIpv6Once();
        backfillOnlineHistoryOnce();
    }

    /** 在线趋势历史回填：上线前没有采样，用会话活跃区间 + 登录记录估算每日在线用户数（只执行一次）。 */
    private void backfillOnlineHistoryOnce() {
        Integer done = jdbc.queryForObject(
                "SELECT COUNT(*) FROM system_setting WHERE k='migration.online_backfill'", Integer.class);
        if (done != null && done > 0) return;
        for (String table : new String[]{"client_login_log", "client_session"}) {
            Integer t = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name=?",
                    Integer.class, table);
            if (t == null || t == 0) return;
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        for (int i = 29; i >= 1; i--) {
            LocalDate day = today.minusDays(i);
            LocalDateTime dayStart = day.atStartOfDay();
            LocalDateTime dayEnd = day.plusDays(1).atStartOfDay();
            Integer users = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM (
                      SELECT user_id FROM client_login_log
                       WHERE result='ok' AND create_time >= ? AND create_time < ? AND user_id IS NOT NULL
                      UNION
                      SELECT user_id FROM client_session
                       WHERE create_time < ? AND last_seen >= ? AND user_id IS NOT NULL
                    ) t
                    """, Integer.class, dayStart, dayEnd, dayEnd, dayStart);
            Integer sessions = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM client_session WHERE create_time < ? AND last_seen >= ?",
                    Integer.class, dayEnd, dayStart);
            jdbc.update("INSERT INTO client_online_sample(sampled_at, online_users, online_sessions, source) VALUES (?,?,?,'history')",
                    day.atTime(12, 0), users == null ? 0 : users, sessions == null ? 0 : sessions);
        }
        seed("migration.online_backfill", "1", "在线趋势历史数据已回填");
    }

    /** 历史日志里的 IPv6 一次性清空（只保留 IPv4）；用 system_setting 标记，之后不再全表扫描。 */
    private void cleanupIpv6Once() {
        Integer done = jdbc.queryForObject("SELECT COUNT(*) FROM system_setting WHERE k='migration.ipv4_cleanup'", Integer.class);
        if (done != null && done > 0) return;
        String[][] cols = {
                {"admin", "last_login_ip"}, {"admin_audit_log", "ip"}, {"agent", "last_login_ip"},
                {"agent_log", "source_ip"}, {"agent_redeem_order", "client_ip"}, {"client_card_log", "ip"},
                {"client_device", "ip"}, {"client_env_report", "ip"}, {"client_integrity_log", "ip"},
                {"client_login_log", "ip"}, {"client_pin_report", "ip"}, {"client_session", "ip"},
                {"client_trust_log", "ip"}, {"client_unbind_log", "ip"},
                {"client_user", "last_heartbeat_ip"}, {"client_user", "last_login_ip"}, {"client_user", "register_ip"}
        };
        String v4 = "^[0-9]{1,3}([.][0-9]{1,3}){3}$";
        for (String[] c : cols) {
            String table = c[0], col = c[1];
            Integer exists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",
                    Integer.class, table, col);
            if (exists == null || exists == 0) continue;
            String nullable = jdbc.queryForObject(
                    "SELECT IS_NULLABLE FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",
                    String.class, table, col);
            // NOT NULL 的列不能写 NULL，空串同样表示"无 IP"
            String blank = "YES".equalsIgnoreCase(nullable) ? "NULL" : "''";
            jdbc.update("UPDATE " + table + " SET " + col + " = SUBSTRING(" + col + ", 8) WHERE LOWER(" + col + ") LIKE '::ffff:%' AND SUBSTRING(" + col + ", 8) REGEXP ?", v4);
            jdbc.update("UPDATE " + table + " SET " + col + " = " + blank + " WHERE " + col + " IS NOT NULL AND " + col + " <> '' AND " + col + " NOT REGEXP ?", v4);
        }
        seed("migration.ipv4_cleanup", "1", "历史 IPv6 地址已清空（只保留 IPv4）");
    }
    /** 首次启动且表为空时，从 classpath:kernel_layouts.json 导入内置布局；之后以数据库为准。 */
    private void seedKernelLayouts() {
        try {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM kernel_layout", Integer.class);
            if (count != null && count > 0) {
                return;
            }
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("kernel_layouts.json")) {
                if (in == null) {
                    log.warn("kernel_layouts.json not found in classpath, kernel_layout stays empty");
                    return;
                }
                JsonNode records = objectMapper.readTree(in).path("records");
                if (!records.isArray() || records.isEmpty()) {
                    return;
                }
                List<Object[]> rows = new ArrayList<>();
                for (JsonNode r : records) {
                    rows.add(new Object[]{
                            r.path("guid").asText().toUpperCase(),
                            r.path("image_age").asInt(),
                            r.path("pdb_name").asText("ntkrnlmp.pdb"),
                            r.path("EprocessSize").asInt(),
                            r.path("Pid").asInt(),
                            r.path("Vm").asInt(),
                            r.path("SectionBase").asInt(),
                            r.path("CreateTime").asInt(),
                            r.path("FullSize").asInt(),
                            r.path("Instance").asInt(),
                            r.path("InstanceSize").asInt(),
                            r.path("WorkingSet").asInt(),
                            r.path("WorkingSetWidth").asInt(8),
                            r.path("support_kind").asText("legacy"),
                            1
                    });
                }
                jdbc.batchUpdate("""
                        INSERT IGNORE INTO kernel_layout
                        (guid,image_age,pdb_name,eprocess_size,pid,vm,section_base,create_time,
                         full_size,instance,instance_size,working_set,working_set_width,support_kind,
                         enabled,created_at,updated_at)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NOW(6),NOW(6))
                        """, rows);
                log.info("kernel_layout seeded with {} records", rows.size());
            }
        } catch (Exception e) {
            // 导入失败不影响服务启动，后台仍可通过 /api/v1/admin/kernel-layouts/import 补数据
            log.warn("seed kernel_layout failed: {}", e.getMessage());
        }
    }

    /** 默认完整性策略：全部 report（不阻断）；leechcore.dll 允许用户替换（allow_unknown=1）。已有行不覆盖。 */
    private void seedIntegrityPolicies() {
        Object[][] rows = {
                {"leechcore.dll", "report", 1,
                        "b36172b574af19b5243ef09cb68e6d2fa84096798abe474620bbb85cd60f848b",
                        "DMA 兼容：允许用户替换 leechcore 版本，只上报不拦"},
                {"vmm.dll", "report", 0,
                        "419ee09a483094d7e1cf7f99733ee505c8e276db2a69d4072e94796791a81443",
                        "MemProcFS 主体"},
                {"leechcore_driver.dll", "report", 0,
                        "18a0125f71ac1a37127207c364024739f134f9bdedc77c68db9e51dcb0736c70",
                        "LeechCore 驱动封装"},
                {"FTD3XX.dll", "report", 0,
                        "3c0fc158fd4aa604c526d58ed8274ae830d53e69e01210cc5b5fa54ec5a9b7c0",
                        "FTDI 驱动库"},
                {"FTD3XXWU.dll", "report", 0,
                        "c507cb40f188740c4a7ba3aae4f848a305192b9b7c9e8e9264b1d66335824bfa",
                        "FTDI 驱动库"},
                {"embree4.dll", "report", 0,
                        "8cdeabd3b0f954f527f692a15bfc73ddb473883df790781a2306f8f1df8980a3",
                        "Embree 射线库"},
        };
        for (Object[] r : rows) {
            jdbc.update("""
                    INSERT IGNORE INTO client_integrity_policy
                    (file_name,mode,allow_unknown,hashes,note,enabled,created_at,updated_at)
                    VALUES (?,?,?,?,?,1,NOW(6),NOW(6))
                    """, r[0], r[1], r[2], r[3], r[4]);
        }
    }

    /** 默认环境检测规则：只首次初始化；已有规则时只记录标记，避免后台删除的默认规则在重启后被补回。 */
    private void seedEnvRules() {
        Integer marked = jdbc.queryForObject(
                "SELECT COUNT(*) FROM system_setting WHERE k='migration.env_rules_seed_v1'", Integer.class);
        if (marked != null && marked > 0) return;

        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM client_env_rule", Integer.class);
        if (existing != null && existing == 0) {
            // 内存修改器
            seedEnvGroup("exe_name", "内存修改器",
                    "cheatengine-x86_64.exe", "cheatengine-i386.exe", "cheatengine.exe", "artmoney.exe");
            seedEnvGroup("name_keyword", "内存修改器", "Cheat Engine", "ArtMoney");

            // 调试器 / 逆向
            seedEnvGroup("exe_name", "调试器/逆向",
                    "x64dbg.exe", "x32dbg.exe", "x96dbg.exe", "ollydbg.exe", "windbg.exe", "windbgx.exe",
                    "ida.exe", "ida64.exe", "idaq.exe", "idaq64.exe", "idaw.exe", "idaw64.exe",
                    "dnspy.exe", "dnspy-x86.exe", "ghidrarun.exe", "binaryninja.exe",
                    "radare2.exe", "rizin.exe", "cutter.exe", "hopper.exe");
            seedEnvGroup("name_keyword", "调试器/逆向",
                    "x64dbg", "IDA Pro", "IDA Free", "dnSpy", "Ghidra", "OllyDbg", "WinDbg",
                    "ReClass", "Binary Ninja", "Radare2", "Rizin", "Cutter", "Hopper");

            // 脱壳 / 导入表修复
            seedEnvGroup("exe_name", "脱壳/修复", "scylla.exe", "importrec.exe", "de4dot.exe", "pe-bear.exe");
            seedEnvGroup("name_keyword", "脱壳/修复", "Scylla", "ImportREC", "PE-bear");

            // 进程/驱动隐藏与反调试
            seedEnvGroup("exe_name", "进程隐藏/反调试", "processhacker.exe", "systeminformer.exe");
            seedEnvGroup("name_keyword", "进程隐藏/反调试", "Process Hacker", "System Informer");
            seedEnvGroup("service_name", "进程隐藏/反调试", "dbk64", "KProcessHacker", "TitanHide");

            // 抓包 / 中间人
            seedEnvGroup("exe_name", "抓包/中间人",
                    "fiddler.exe", "reqable.exe", "charles.exe", "mitmproxy.exe", "httpdebuggerui.exe");
            seedEnvGroup("name_keyword", "抓包/中间人", "Fiddler", "Reqable", "Charles", "mitmproxy", "HTTP Debugger");

            // 自身被调试
            seedEnvRule("debugger_attached", "debugger_attached", "自身被调试", "调试器附加");
        }
        seed("migration.env_rules_seed_v1", "1", "环境检测默认规则已初始化");
    }

    private void seedEnvGroup(String type, String category, String... patterns) {
        for (String p : patterns) seedEnvRule(type, p, p, category);
    }

    private void seedEnvRule(String type, String pattern, String label, String note) {
        jdbc.update("""
                INSERT IGNORE INTO client_env_rule
                (match_type,pattern,label,enabled,auto_delete,note,created_at,updated_at)
                VALUES (?,?,?,1,0,?,NOW(6),NOW(6))
                """, type, pattern, label, note);
    }

    private void addColumnOn(String table, String name, String definition) {
        Integer t = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name=?", Integer.class, table);
        if (t == null || t == 0) return;
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?", Integer.class, table, name);
        if (n == null || n == 0) jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + name + " " + definition);
    }

    /** 白名单从「每 hwid 唯一」升级为「每 (hwid, 规则) 唯一」：删旧唯一键，补新唯一键 */
    private void ensureEnvWhitelistScopeIndex() {
        String product = jdbc.execute((java.sql.Connection c) -> c.getMetaData().getDatabaseProductName());
        boolean mysql = product != null && product.toLowerCase(java.util.Locale.ROOT).contains("mysql");
        if (hasIndex("client_env_whitelist", "uk_env_whitelist_hwid")) {
            jdbc.execute(mysql
                    ? "ALTER TABLE client_env_whitelist DROP INDEX uk_env_whitelist_hwid"
                    : "DROP INDEX uk_env_whitelist_hwid");
        }
        if (!hasIndex("client_env_whitelist", "uk_env_whitelist_scope")) {
            jdbc.execute("""
                    CREATE UNIQUE INDEX uk_env_whitelist_scope
                    ON client_env_whitelist (hwid, rule_type, rule_pattern)
                    """);
        }
    }

    /** 索引是否存在：走 JDBC 元数据，MySQL / H2 都能用（information_schema.statistics 在 H2 上不存在） */
    private boolean hasIndex(String table, String index) {
        Boolean found = jdbc.execute((java.sql.Connection c) -> {
            String want = index.toLowerCase(java.util.Locale.ROOT);
            java.sql.DatabaseMetaData md = c.getMetaData();
            for (String name : new String[]{table, table.toUpperCase(java.util.Locale.ROOT)}) {
                try (java.sql.ResultSet rs = md.getIndexInfo(c.getCatalog(), null, name, false, false)) {
                    while (rs.next()) {
                        String n = rs.getString("INDEX_NAME");
                        if (n != null && n.toLowerCase(java.util.Locale.ROOT).equals(want)) return true;
                    }
                }
            }
            return false;
        });
        return Boolean.TRUE.equals(found);
    }

    private void addColumn(String name,String definition) {
        Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name=?",Integer.class,name);
        if(n==null || n==0) jdbc.execute("ALTER TABLE agent_card ADD COLUMN "+name+" "+definition);
    }
    private void seed(String key,String value,String label) {
        jdbc.update("INSERT INTO system_setting(k,v,label) VALUES(?,?,?) ON DUPLICATE KEY UPDATE k=VALUES(k)",key,value,label);
    }
}
