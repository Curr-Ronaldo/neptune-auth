package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientEnvReport;
import com.neptune.auth.domain.entity.ClientEnvRule;
import com.neptune.auth.domain.entity.ClientEnvWhitelist;
import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.ClientEnvReportMapper;
import com.neptune.auth.mapper.ClientEnvRuleMapper;
import com.neptune.auth.mapper.ClientEnvWhitelistMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 客户端环境检测（调试器 / 逆向 / 抓包等破解环境）：规则下发 + 证据上报 + 自动封号 + 豁免（只免封号）。
 *
 * 职责分工：客户端自己判内置高危集合、命中即自删除自身 exe；服务端只按上报证据封号。
 * 规则表 client_env_rule 在线可改；客户端启动/心跳拉取 GET /env-policy（规则串 + 本机 hwid 的
 * 豁免信息）；有命中 POST /env-report 上传证据（items JSON 字符串 + 会话 proof）。
 * 服务端验 proof、按豁免剔除后去重、命中即封账号（只改 client_user，不动卡密）。
 * 豁免（整机或单条规则）只影响封号，不下发、也不影响客户端的自删除。
 */
@Service
public class ClientEnvGuardService {

    private static final Logger log = LoggerFactory.getLogger(ClientEnvGuardService.class);
    private static final int MAX_ITEMS = 64;
    private static final int DEDUPE_MINUTES = 10;
    /** 带环境上报能力的最低客户端版本（心跳 body 的 v 字段）；低于它的老客户端不做缺报检查 */
    public static final String MIN_ENV_VERSION = "1.0.11";

    public static final String KEY_ENABLED = "client.env_guard_enabled";
    public static final String KEY_AUTO_BAN = "client.env_guard_auto_ban";
    public static final String KEY_MISSING_BAN = "client.env_guard_missing_ban";

    private static final Set<String> MATCH_TYPES =
            Set.of("exe_name", "name_keyword", "service_name", "debugger_attached");

    private final ClientEnvRuleMapper ruleMapper;
    private final ClientEnvReportMapper reportMapper;
    private final ClientEnvWhitelistMapper whitelistMapper;
    private final ClientSessionMapper sessionMapper;
    private final ClientUserMapper userMapper;
    private final SystemSettingMapper settingMapper;
    private final ClientSecurityService security;
    private final AdminConfigService adminConfig;
    private final ApiSignService signService;
    private final ClientReleaseService releaseService;
    private final ObjectMapper json;
    /** 上报查重 + 插入的独立事务：登录上报与心跳首轮上报几乎同时到达，必须提交后再释放锁 */
    private final TransactionTemplate reportTx;
    private static final Object REPORT_LOCK = new Object();

    public ClientEnvGuardService(ClientEnvRuleMapper ruleMapper,
                                 ClientEnvReportMapper reportMapper,
                                 ClientEnvWhitelistMapper whitelistMapper,
                                 ClientSessionMapper sessionMapper,
                                 ClientUserMapper userMapper,
                                 SystemSettingMapper settingMapper,
                                 ClientSecurityService security,
                                 AdminConfigService adminConfig,
                                 ApiSignService signService,
                                 ClientReleaseService releaseService,
                                 ObjectMapper json,
                                 PlatformTransactionManager txManager) {
        this.ruleMapper = ruleMapper;
        this.reportMapper = reportMapper;
        this.whitelistMapper = whitelistMapper;
        this.sessionMapper = sessionMapper;
        this.userMapper = userMapper;
        this.settingMapper = settingMapper;
        this.security = security;
        this.adminConfig = adminConfig;
        this.signService = signService;
        this.releaseService = releaseService;
        this.json = json;
        this.reportTx = new TransactionTemplate(txManager);
        this.reportTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ══ 客户端：策略下发 ═══════════════════════════════════════════

    /**
     * GET /api/v1/client/env-policy：规则串 "match_type|pattern|label|exempt;..." + 本机是否白名单。
     *
     * 第 4 段 exempt=1 表示这条规则对本机豁免（只放过这一条，其它规则照旧）。
     * 老客户端只解析前三段，多出的 "|1" 只会出现在展示名末尾，不影响判定逻辑。
     */
    public Map<String, Object> policyPayload(String hwid) {
        List<ClientEnvRule> rules = ruleMapper.selectList(new LambdaQueryWrapper<ClientEnvRule>()
                .eq(ClientEnvRule::getEnabled, 1)
                .orderByAsc(ClientEnvRule::getId));
        Set<String> exempt = exemptionKeys(hwid);
        StringBuilder sb = new StringBuilder();
        int exemptCount = 0;
        for (ClientEnvRule r : rules) {
            String type = r.getMatchType() == null ? "" : r.getMatchType().trim();
            String pattern = r.getPattern() == null ? "" : r.getPattern().trim();
            if (type.isEmpty() || pattern.isEmpty()) continue;
            boolean skip = exempt.contains(ruleKey(type, pattern));
            if (skip) ++exemptCount;
            if (sb.length() > 0) sb.append(';');
            sb.append(type).append('|').append(pattern).append('|')
                    .append(r.getLabel() == null ? "" : r.getLabel().trim())
                    .append('|').append(skip ? "1" : "0");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("whitelisted", isWhitelisted(hwid) ? 1 : 0);
        out.put("rules", sb.toString());
        out.put("count", rules.size());
        out.put("exempt_count", exemptCount);
        return out;
    }

    // ══ 客户端：证据上报 ═══════════════════════════════════════════

    /**
     * POST /api/v1/client/env-report。
     * body: { session_id, hwid, items:"[...]", deleted:"[...]", self_sha256, proof }
     * proof = HMAC(session_key, "env|sid|sha256(items + deleted))，session_key 与完整性上报同一公式。
     */
    @Transactional
    public Map<String, Object> report(String sessionId, String hwid, String itemsJson, String deletedJson,
                                      String selfSha256, String proof, String ip) {
        String items = itemsJson == null ? "" : itemsJson;
        String deleted = deletedJson == null || deletedJson.isBlank() ? "[]" : deletedJson;
        ClientSession s = (sessionId == null || sessionId.isBlank())
                ? null : security.findBySessionId(sessionId);
        Long userId = s == null ? null : s.getUserId();
        String username = s == null ? null : s.getUsername();

        boolean proofOk = s != null && hwid != null && !hwid.isBlank()
                && signService.verifySessionProof(sessionId, hwid,
                signService.sha256Hex((items + deleted).getBytes(StandardCharsets.UTF_8)), proof, "env");
        if (!proofOk && userId != null) {
            adminConfig.raiseRisk("env_proof", "medium", String.valueOf(userId),
                    "环境上报会话证明校验失败 ip=" + ip);
        }
        if (s != null) {
            ClientSession patch = new ClientSession();
            patch.setId(s.getId());
            patch.setEnvReportAt(LocalDateTime.now());
            sessionMapper.updateById(patch);
        }

        List<Map<String, Object>> itemsList = parseList(items);
        List<Map<String, Object>> deletedList = parseList(deleted);
        boolean whitelisted = isWhitelisted(hwid);
        // 规则级白名单：命中项若正是本机被豁免的那一条，则不计入封禁/自删，但仍写进证据
        Set<String> exemptKeys = exemptionKeys(hwid);
        List<Map<String, Object>> effective = new ArrayList<>();
        int exemptHits = 0;
        for (Map<String, Object> it : itemsList) {
            if (exemptKeys.contains(hitKey(it))) ++exemptHits;
            else effective.add(it);
        }
        boolean trusted = proofOk && s != null;
        boolean guardOn = enabled();

        // 自身 exe 哈希与当前发布版本比对：只记风控，不再自动封号（开关与动作已移除）
        if (trusted && guardOn && !whitelisted && selfSha256 != null && selfSha256.matches("[0-9a-fA-F]{64}")) {
            String current = currentReleaseSha();
            if (current != null && !current.isBlank() && !current.equalsIgnoreCase(selfSha256)) {
                adminConfig.raiseRisk("client_hash_mismatch", "high", String.valueOf(userId),
                        "self=" + selfSha256 + " current=" + current);
            }
        }

        // 客户端自删除由客户端内置高危集合独立完成，服务端不再下发 self_delete；

        int recorded = 0;
        int duplicates = 0;
        boolean bannedNow = false;
        if (!itemsList.isEmpty()) {
            String itemsSha = signService.sha256Hex(items.getBytes(StandardCharsets.UTF_8));
            if (trusted && guardOn && !whitelisted && !effective.isEmpty() && boolSetting(KEY_AUTO_BAN, true)) {
                bannedNow = banAccount(userId, buildBanReason(effective), "items=" + cut(items, 400));
            }
            boolean bannedFlag = bannedNow || isUserBanned(userId);
            final int exemptTotal = exemptHits;
            // 登录上报和心跳首轮上报几乎同时到达，查重 + 插入必须原子化，否则会各插一条
            boolean inserted = insertDedupedReport(trusted, userId, hwid, itemsSha, null,
                    LocalDateTime.now().minusMinutes(DEDUPE_MINUTES), () -> {
                        ClientEnvReport row = new ClientEnvReport();
                        row.setUserId(userId);
                        row.setSessionId(cut(sessionId, 128));
                        row.setUsername(cut(username, 64));
                        row.setHwid(cut(hwid, 128));
                        row.setIp(cut(ip, 64));
                        row.setItems(cut(items, 60000));
                        row.setItemsSha(itemsSha);
                        row.setHitCount(itemsList.size());
                        row.setExemptHits(exemptTotal);
                        row.setBanned(bannedFlag ? 1 : 0);
                        row.setWhitelisted(whitelisted ? 1 : 0);
                        row.setProofOk(proofOk ? 1 : 0);
                        row.setSelfSha256(validSha(selfSha256) ? selfSha256.toLowerCase(Locale.ROOT) : null);
                        row.setCreatedAt(LocalDateTime.now());
                        return row;
                    });
            if (inserted) ++recorded; else ++duplicates;
        } else if (trusted && !deletedList.isEmpty()) {
            // 自动删除回执行（hit_count=0），同样按回执内容去重
            String receipt = cut(deleted, 60000);
            boolean inserted = insertDedupedReport(true, userId, hwid, null, receipt,
                    LocalDateTime.now().minusMinutes(DEDUPE_MINUTES), () -> {
                        ClientEnvReport row = new ClientEnvReport();
                        row.setUserId(userId);
                        row.setSessionId(cut(sessionId, 128));
                        row.setUsername(cut(username, 64));
                        row.setHwid(cut(hwid, 128));
                        row.setIp(cut(ip, 64));
                        row.setItems("[]");
                        row.setHitCount(0);
                        row.setBanned(0);
                        row.setWhitelisted(whitelisted ? 1 : 0);
                        row.setProofOk(1);
                        row.setSelfSha256(validSha(selfSha256) ? selfSha256.toLowerCase(Locale.ROOT) : null);
                        row.setDeleteReceipt(receipt);
                        row.setCreatedAt(LocalDateTime.now());
                        return row;
                    });
            if (inserted) ++recorded; else ++duplicates;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("recorded", recorded);
        out.put("duplicates", duplicates);
        out.put("proof_ok", proofOk);
        out.put("banned", bannedNow || isUserBanned(userId) ? 1 : 0);
        out.put("whitelisted", whitelisted ? 1 : 0);
        out.put("exempt_hits", exemptHits);
        return out;
    }

    // ══ 心跳：缺报检测（只对带 env 能力的新版本做，避免误封老客户端）══════

    public void checkHeartbeat(ClientSession s, ClientUser u, String clientVersion, long intervalMs) {
        if (s == null || u == null) return;
        if (!enabled()) return;
        if (clientVersion == null || clientVersion.isBlank()
                || compareVersion(clientVersion.trim(), MIN_ENV_VERSION) < 0) return;
        if (isWhitelisted(s.getHwid())) return;
        long windowMs = Math.max(intervalMs * 3L, 90_000L);
        LocalDateTime at = s.getEnvReportAt();
        if (at != null && at.isAfter(LocalDateTime.now().minusNanos(windowMs * 1_000_000L))) return;

        adminConfig.raiseRisk("env_missing", "high", String.valueOf(u.getId()),
                "客户端版本=" + clientVersion + " 超过3个心跳周期未收到环境上报");
        if (boolSetting(KEY_MISSING_BAN, false)) {
            banAccount(u.getId(), "环境检测连续缺报（疑似篡改客户端）", "version=" + clientVersion);
        }
    }

    // ══ 封号：只改 client_user，不动卡密 ═════════════════════════════

    private boolean banAccount(Long userId, String reason, String riskDetail) {
        if (userId == null) return false;
        ClientUser u = userMapper.selectById(userId);
        if (u == null) return false;
        if ("banned".equals(u.getStatus()) && u.getEnabled() != null && u.getEnabled() == 0) {
            return false;
        }
        String r = cut(reason, 255);
        u.setStatus("banned");
        u.setEnabled(0);
        u.setBanReason(r);
        userMapper.updateById(u);
        security.kickUser(userId, r);
        adminConfig.raiseRisk("env_high_risk", "high", String.valueOf(userId), cut(riskDetail, 500));
        return true;
    }

    private boolean isUserBanned(Long userId) {
        if (userId == null) return false;
        ClientUser u = userMapper.selectById(userId);
        return u != null && ("banned".equals(u.getStatus())
                || (u.getEnabled() != null && u.getEnabled() == 0));
    }

    private static String buildBanReason(List<Map<String, Object>> items) {
        StringBuilder sb = new StringBuilder("检测到破解环境：");
        int n = items.size();
        int show = Math.min(3, n);
        for (int i = 0; i < show; i++) {
            if (i > 0) sb.append('、');
            Map<String, Object> it = items.get(i);
            String name = str(it.get("name"));
            String path = str(it.get("path"));
            sb.append(name == null || name.isBlank() ? "未知项" : name);
            if (path != null && !path.isBlank()) sb.append(" (").append(path).append(')');
        }
        if (n > show) sb.append(" 等 ").append(n).append(" 项");
        return sb.toString();
    }

    // ══ 管理端：规则 ═══════════════════════════════════════════════

    public List<Map<String, Object>> listRules() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClientEnvRule r : ruleMapper.selectList(new LambdaQueryWrapper<ClientEnvRule>()
                .orderByAsc(ClientEnvRule::getId))) {
            out.add(ruleView(r));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> upsertRule(Map<String, Object> body) {
        if (body == null) throw new BusinessException("请求体不能为空", 400);
        String type = str(body.get("match_type"));
        if (type == null) type = str(body.get("matchType"));
        type = type == null ? "" : type.trim();
        if (!MATCH_TYPES.contains(type)) {
            throw new BusinessException("match_type 只能是 exe_name / name_keyword / service_name / debugger_attached", 400);
        }
        String pattern = str(body.get("pattern"));
        pattern = pattern == null ? "" : pattern.trim();
        if (pattern.isEmpty() || pattern.length() > 128) {
            throw new BusinessException("pattern 不能为空且不超过 128 字符", 400);
        }
        if (pattern.contains("|") || pattern.contains(";")) {
            throw new BusinessException("pattern 不能包含 | 或 ;", 400);
        }
        String label = str(body.get("label"));
        label = label == null ? pattern : label.trim();
        if (label.length() > 128) label = label.substring(0, 128);
        if (label.contains("|") || label.contains(";")) {
            throw new BusinessException("label 不能包含 | 或 ;", 400);
        }
        String note = cut(str(body.get("note")), 255);
        int enabled = truthyOr(body.get("enabled"), true) ? 1 : 0;
        int autoDelete = truthyOr(body.get("auto_delete") != null ? body.get("auto_delete") : body.get("autoDelete"), false) ? 1 : 0;

        Long id = longVal(body.get("id"));
        ClientEnvRule row = id != null ? ruleMapper.selectById(id) : ruleMapper.selectOne(
                new LambdaQueryWrapper<ClientEnvRule>()
                        .eq(ClientEnvRule::getMatchType, type)
                        .eq(ClientEnvRule::getPattern, pattern)
                        .last("LIMIT 1"));
        boolean insert = row == null;
        if (insert) {
            row = new ClientEnvRule();
            row.setCreatedAt(LocalDateTime.now());
        }
        row.setMatchType(type);
        row.setPattern(pattern);
        row.setLabel(label);
        row.setEnabled(enabled);
        row.setAutoDelete(autoDelete);
        row.setNote(note);
        row.setUpdatedAt(LocalDateTime.now());
        if (insert) ruleMapper.insert(row); else ruleMapper.updateById(row);
        return ruleView(row);
    }

    public Map<String, Object> deleteRule(Long id) {
        ClientEnvRule row = ruleMapper.selectById(id);
        if (row == null) throw new BusinessException("规则不存在", 404);
        ruleMapper.deleteById(id);
        return Map.of("ok", true);
    }

    private Map<String, Object> ruleView(ClientEnvRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("match_type", r.getMatchType());
        m.put("pattern", r.getPattern());
        m.put("label", r.getLabel() == null ? "" : r.getLabel());
        m.put("enabled", r.getEnabled() != null && r.getEnabled() == 0 ? 0 : 1);
        m.put("auto_delete", r.getAutoDelete() != null && r.getAutoDelete() == 1 ? 1 : 0);
        m.put("note", r.getNote() == null ? "" : r.getNote());
        m.put("created_at", r.getCreatedAt());
        m.put("updated_at", r.getUpdatedAt());
        return m;
    }

    // ══ 管理端：上报记录（封禁证据）═══════════════════════════════════

    public Map<String, Object> listReports(int page, int pageSize, String username, String hwid, String banned) {
        LambdaQueryWrapper<ClientEnvReport> qw = new LambdaQueryWrapper<>();
        if (username != null && !username.isBlank()) qw.like(ClientEnvReport::getUsername, username.trim());
        if (hwid != null && !hwid.isBlank()) qw.eq(ClientEnvReport::getHwid, hwid.trim());
        if ("1".equals(banned)) qw.eq(ClientEnvReport::getBanned, 1);
        else if ("0".equals(banned)) qw.eq(ClientEnvReport::getBanned, 0);
        qw.orderByDesc(ClientEnvReport::getId);
        Page<ClientEnvReport> p = reportMapper.selectPage(
                new Page<>(Math.max(1, page), Math.max(1, Math.min(200, pageSize))), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientEnvReport r : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("user_id", r.getUserId());
            m.put("username", r.getUsername());
            m.put("session_id", r.getSessionId());
            m.put("hwid", r.getHwid());
            m.put("ip", r.getIp());
            m.put("hit_count", r.getHitCount());
            m.put("exempt_hits", r.getExemptHits() == null ? 0 : r.getExemptHits());
            m.put("banned", r.getBanned() != null && r.getBanned() == 1 ? 1 : 0);
            m.put("whitelisted", r.getWhitelisted() != null && r.getWhitelisted() == 1 ? 1 : 0);
            m.put("proof_ok", r.getProofOk() != null && r.getProofOk() == 1 ? 1 : 0);
            m.put("self_sha256", r.getSelfSha256());
            m.put("items", parseList(r.getItems()));
            m.put("deleted", parseList(r.getDeleteReceipt()));
            m.put("created_at", r.getCreatedAt());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", p.getCurrent());
        out.put("page_size", p.getSize());
        return out;
    }

    // ══ 管理端：白名单 ═════════════════════════════════════════════

    public List<Map<String, Object>> listWhitelist() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClientEnvWhitelist w : whitelistMapper.selectList(new LambdaQueryWrapper<ClientEnvWhitelist>()
                .orderByDesc(ClientEnvWhitelist::getId))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", w.getId());
            m.put("hwid", w.getHwid());
            m.put("rule_id", w.getRuleId());
            m.put("rule_type", w.getRuleType() == null ? "" : w.getRuleType());
            m.put("rule_pattern", w.getRulePattern() == null ? "" : w.getRulePattern());
            m.put("scope", scopeText(w));
            m.put("note", w.getNote() == null ? "" : w.getNote());
            m.put("created_by", w.getCreatedBy() == null ? "" : w.getCreatedBy());
            m.put("created_at", w.getCreatedAt());
            out.add(m);
        }
        return out;
    }

    /** 整机豁免（ruleType/rulePattern 均为空）还是单条规则豁免，给管理端展示用 */
    private static String scopeText(ClientEnvWhitelist w) {
        String t = w.getRuleType() == null ? "" : w.getRuleType().trim();
        String p = w.getRulePattern() == null ? "" : w.getRulePattern().trim();
        return t.isEmpty() || p.isEmpty() ? "整机" : t + " · " + p;
    }

    /**
     * 加白名单。
     * ruleType 为空 = 整机豁免（旧行为：不扫描、不封、不自删）；
     * ruleType + rulePattern 非空 = 只豁免这一条规则，命中其它规则照旧封号。
     */
    public Map<String, Object> addWhitelist(String hwid, String ruleType, String rulePattern,
                                            String note, String operator) {
        String h = hwid == null ? "" : hwid.trim();
        if (h.isEmpty() || h.length() > 128) throw new BusinessException("hwid 不能为空且不超过 128 字符", 400);
        String type = ruleType == null ? "" : ruleType.trim().toLowerCase(Locale.ROOT);
        String pattern = rulePattern == null ? "" : rulePattern.trim();
        if (type.isEmpty() != pattern.isEmpty()) {
            throw new BusinessException("按规则豁免时 rule_type 与 rule_pattern 必须同时提供", 400);
        }
        if (!type.isEmpty() && !MATCH_TYPES.contains(type)) {
            throw new BusinessException("rule_type 只能是 exe_name / name_keyword / service_name / debugger_attached", 400);
        }
        if (pattern.length() > 128) throw new BusinessException("rule_pattern 不超过 128 字符", 400);
        Long ruleId = null;
        if (!type.isEmpty()) {
            ClientEnvRule rule = ruleMapper.selectOne(new LambdaQueryWrapper<ClientEnvRule>()
                    .eq(ClientEnvRule::getMatchType, type)
                    .eq(ClientEnvRule::getPattern, pattern)
                    .last("LIMIT 1"));
            if (rule != null) ruleId = rule.getId();
        }

        ClientEnvWhitelist exists = whitelistMapper.selectOne(new LambdaQueryWrapper<ClientEnvWhitelist>()
                .eq(ClientEnvWhitelist::getHwid, h)
                .eq(ClientEnvWhitelist::getRuleType, type)
                .eq(ClientEnvWhitelist::getRulePattern, pattern)
                .last("LIMIT 1"));
        if (exists == null) {
            ClientEnvWhitelist w = new ClientEnvWhitelist();
            w.setHwid(h);
            w.setRuleId(ruleId);
            w.setRuleType(type);
            w.setRulePattern(pattern);
            w.setNote(cut(note, 255));
            w.setCreatedBy(cut(operator, 64));
            w.setCreatedAt(LocalDateTime.now());
            whitelistMapper.insert(w);
        } else {
            boolean dirty = false;
            if (ruleId != null && !ruleId.equals(exists.getRuleId())) {
                exists.setRuleId(ruleId);
                dirty = true;
            }
            if (note != null && !note.isBlank()) {
                exists.setNote(cut(note, 255));
                dirty = true;
            }
            if (dirty) whitelistMapper.updateById(exists);
        }
        return Map.of("ok", true);
    }

    public Map<String, Object> deleteWhitelist(Long id) {
        ClientEnvWhitelist w = whitelistMapper.selectById(id);
        if (w == null) throw new BusinessException("白名单不存在", 404);
        whitelistMapper.deleteById(id);
        return Map.of("ok", true);
    }

    /** 整机豁免：该 hwid 有一条 rule_type 为空的记录 */
    private boolean isWhitelisted(String hwid) {
        if (hwid == null || hwid.isBlank()) return false;
        Long n = whitelistMapper.selectCount(new LambdaQueryWrapper<ClientEnvWhitelist>()
                .eq(ClientEnvWhitelist::getHwid, hwid.trim())
                .and(w -> w.isNull(ClientEnvWhitelist::getRuleType)
                        .or().eq(ClientEnvWhitelist::getRuleType, "")));
        return n != null && n > 0;
    }

    /** 本机规则级豁免集合：exe_name|cheatengine.exe 这类 "type|pattern"（全部小写） */
    private Set<String> exemptionKeys(String hwid) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (hwid == null || hwid.isBlank()) return out;
        for (ClientEnvWhitelist w : whitelistMapper.selectList(new LambdaQueryWrapper<ClientEnvWhitelist>()
                .eq(ClientEnvWhitelist::getHwid, hwid.trim()))) {
            String type = w.getRuleType() == null ? "" : w.getRuleType().trim();
            String pattern = w.getRulePattern() == null ? "" : w.getRulePattern().trim();
            if (!type.isEmpty() && !pattern.isEmpty()) out.add(ruleKey(type, pattern));
        }
        return out;
    }

    private static String ruleKey(String type, String pattern) {
        return (type == null ? "" : type.trim().toLowerCase(Locale.ROOT)) + "|"
                + (pattern == null ? "" : pattern.trim().toLowerCase(Locale.ROOT));
    }

    /** 客户端上报的命中项 → 规则 key（name_keyword 的 name 就是命中的关键词） */
    private static String hitKey(Map<String, Object> it) {
        return ruleKey(str(it.get("kind")), str(it.get("name")));
    }

    // ══ 管理端：开关 ═══════════════════════════════════════════════

    public Map<String, Object> getSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", boolSetting(KEY_ENABLED, true));
        out.put("auto_ban", boolSetting(KEY_AUTO_BAN, true));
        out.put("missing_ban", boolSetting(KEY_MISSING_BAN, false));
        return out;
    }

    public Map<String, Object> saveSettings(Map<String, Object> body) {
        if (body == null) throw new BusinessException("请求体不能为空", 400);
        setSetting(KEY_ENABLED, truthyOr(body.get("enabled"), true));
        setSetting(KEY_AUTO_BAN, truthyOr(body.get("auto_ban"), true));
        setSetting(KEY_MISSING_BAN, truthyOr(body.get("missing_ban"), false));
        return getSettings();
    }

    private boolean boolSetting(String key, boolean def) {
        try {
            SystemSetting s = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                    .eq(SystemSetting::getKeyName, key).last("LIMIT 1"));
            if (s == null || s.getKeyValue() == null || s.getKeyValue().isBlank()) return def;
            String v = s.getKeyValue().trim().toLowerCase(Locale.ROOT);
            return "1".equals(v) || "true".equals(v) || "yes".equals(v);
        } catch (Exception e) {
            return def;
        }
    }

    private void setSetting(String key, boolean value) {
        SystemSetting s = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKeyName, key).last("LIMIT 1"));
        if (s == null) return;
        s.setKeyValue(value ? "1" : "0");
        settingMapper.updateById(s);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private String currentReleaseSha() {
        try {
            ClientRelease r = releaseService.current();
            return r == null ? null : r.getSha256();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 锁内「查重 + 插入」，插入放在独立事务（REQUIRES_NEW）里：提交完成后才释放锁，
     * 后到的并发上报一定能查到前一条已提交记录，避免同一时间落两条。
     */
    private boolean insertDedupedReport(boolean dedupe, Long userId, String hwid, String itemsSha,
                                        String deleteReceipt, LocalDateTime cutoff,
                                        java.util.function.Supplier<ClientEnvReport> rowFactory) {
        synchronized (REPORT_LOCK) {
            Boolean ok = reportTx.execute(status -> {
                if (dedupe && userId != null) {
                    LambdaQueryWrapper<ClientEnvReport> qw = new LambdaQueryWrapper<ClientEnvReport>()
                            .eq(ClientEnvReport::getUserId, userId)
                            .gt(ClientEnvReport::getCreatedAt, cutoff);
                    if (itemsSha != null) {
                        qw.eq(ClientEnvReport::getItemsSha, itemsSha);
                    } else if (deleteReceipt != null) {
                        qw.eq(ClientEnvReport::getDeleteReceipt, deleteReceipt);
                    }
                    if (hwid != null && !hwid.isBlank()) qw.eq(ClientEnvReport::getHwid, hwid);
                    Long n = reportMapper.selectCount(qw);
                    if (n != null && n > 0) return false;
                }
                reportMapper.insert(rowFactory.get());
                return true;
            });
            return Boolean.TRUE.equals(ok);
        }
    }

    private boolean enabled() {
        return boolSetting(KEY_ENABLED, true);
    }

    private static boolean validSha(String s) {
        return s != null && s.matches("[0-9a-fA-F]{64}");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseList(String raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        try {
            Object parsed = json.readValue(raw, List.class);
            if (parsed instanceof List<?> list) {
                for (Object item : list) {
                    if (out.size() >= MAX_ITEMS) break;
                    if (item instanceof Map<?, ?> map) out.add((Map<String, Object>) map);
                }
            }
        } catch (Exception e) {
            log.debug("环境上报 JSON 解析失败: {}", e.getMessage());
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static boolean truthyOr(Object o, boolean def) {
        if (o == null) return def;
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.intValue() != 0;
        String s = String.valueOf(o).trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return def;
        return "1".equals(s) || "true".equals(s) || "yes".equals(s) || "on".equals(s);
    }

    private static Long longVal(Object o) {
        if (o == null) return null;
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 版本比较：1.0.11 > 1.0.9；非数字段按 0 处理 */
    public static int compareVersion(String a, String b) {
        String[] pa = a == null ? new String[0] : a.trim().split("\\.");
        String[] pb = b == null ? new String[0] : b.trim().split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? num(pa[i]) : 0;
            int y = i < pb.length ? num(pb[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }
}
