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

    private void addColumn(String name,String definition) {
        Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name=?",Integer.class,name);
        if(n==null || n==0) jdbc.execute("ALTER TABLE agent_card ADD COLUMN "+name+" "+definition);
    }
    private void seed(String key,String value,String label) {
        jdbc.update("INSERT INTO system_setting(k,v,label) VALUES(?,?,?) ON DUPLICATE KEY UPDATE k=VALUES(k)",key,value,label);
    }
}
