package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientIntegrityLog;
import com.neptune.auth.domain.entity.ClientIntegrityPolicy;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.mapper.ClientIntegrityLogMapper;
import com.neptune.auth.mapper.ClientIntegrityPolicyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 客户端运行库完整性：策略下发 + 异常上报。
 *
 * 策略在线可改（后台「完整性校验」页），客户端启动/心跳时拉取：
 *   - report：只上报，不阻断；
 *   - enforce 且 allow_unknown=0：哈希不在白名单时客户端拒绝加载该 DLL。
 * leechcore.dll 默认 allow_unknown=1（用户换 leechcore 版本兼容其它 DMA 硬件，只上报）。
 * 上报的 proof 由客户端 VMP 保护函数用会话密钥派生，服务端验证不过只记风控，不直接踢人。
 */
@Service
public class ClientIntegrityService {

    private static final Logger log = LoggerFactory.getLogger(ClientIntegrityService.class);
    private static final int MAX_ITEMS = 64;
    private static final int DEDUPE_MINUTES = 10;

    private final ClientIntegrityPolicyMapper policyMapper;
    private final ClientIntegrityLogMapper logMapper;
    private final ClientSecurityService security;
    private final ClientDeviceService deviceService;
    private final ApiSignService signService;
    private final ObjectMapper json;

    public ClientIntegrityService(ClientIntegrityPolicyMapper policyMapper,
                                  ClientIntegrityLogMapper logMapper,
                                  ClientSecurityService security,
                                  ClientDeviceService deviceService,
                                  ApiSignService signService,
                                  ObjectMapper json) {
        this.policyMapper = policyMapper;
        this.logMapper = logMapper;
        this.security = security;
        this.deviceService = deviceService;
        this.signService = signService;
        this.json = json;
    }

    // ══ 客户端：策略下发 ═══════════════════════════════════════════

    /** GET /api/v1/client/integrity-policy：扁平的 "文件|模式|允许未知|哈希1,哈希2;..." 串 */
    public Map<String, Object> policyPayload() {
        List<ClientIntegrityPolicy> rows = enabledPolicies();
        StringBuilder sb = new StringBuilder();
        for (ClientIntegrityPolicy row : rows) {
            String file = row.getFileName() == null ? "" : row.getFileName().trim();
            if (file.isEmpty()) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(file).append('|')
                    .append("enforce".equalsIgnoreCase(row.getMode()) ? "enforce" : "report").append('|')
                    .append(row.getAllowUnknown() != null && row.getAllowUnknown() == 1 ? '1' : '0')
                    .append('|').append(cleanHashes(row.getHashes()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("policy", sb.toString());
        out.put("count", rows.size());
        return out;
    }

    private List<ClientIntegrityPolicy> enabledPolicies() {
        return policyMapper.selectList(new LambdaQueryWrapper<ClientIntegrityPolicy>()
                .eq(ClientIntegrityPolicy::getEnabled, 1)
                .orderByAsc(ClientIntegrityPolicy::getId));
    }

    // ══ 客户端：异常上报 ═══════════════════════════════════════════

    /**
     * POST /api/v1/client/integrity-report。
     *
     * body: { session_id, hwid, items:"[ {file, sha256, kind, detail} ]", proof }
     * items 是 JSON 字符串（不是数组），服务端按原串算 sha256 校验 proof。
     */
    @Transactional
    public Map<String, Object> report(String sessionId, String hwid, String itemsJson, String proof,
                                      String ip) {
        Long userId = null;
        if (sessionId != null && !sessionId.isBlank()) {
            ClientSession s = security.findBySessionId(sessionId);
            if (s != null) userId = s.getUserId();
        }
        boolean proofOk = sessionId != null && !sessionId.isBlank()
                && signService.verifySessionProof(sessionId, hwid,
                signService.sha256Hex(itemsJson == null ? new byte[0]
                        : itemsJson.getBytes(java.nio.charset.StandardCharsets.UTF_8)), proof);
        if (!proofOk && userId != null) {
            deviceService.raiseDeviceRisk(userId, "integrity_proof",
                    "完整性上报会话证明校验失败 ip=" + ip);
        }

        List<Map<String, Object>> items = parseItems(itemsJson);
        int recorded = 0;
        int duplicates = 0;
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(DEDUPE_MINUTES);
        for (Map<String, Object> item : items) {
            String file = cut(str(item.get("file")), 128);
            if (file == null || file.isBlank()) continue;
            String found = cut(str(item.get("sha256")), 64);
            String kind = cut(str(item.get("kind")), 32);
            if (kind == null || kind.isBlank()) kind = "unknown";
            String detail = cut(str(item.get("detail")), 512);

            if (userId != null && existsRecent(userId, file, kind, found, cutoff)) {
                ++duplicates;
                continue;
            }
            ClientIntegrityLog row = new ClientIntegrityLog();
            row.setUserId(userId);
            row.setSessionId(cut(sessionId, 128));
            row.setHwid(cut(hwid, 128));
            row.setFileName(file);
            row.setFoundHash(found);
            row.setKind(kind);
            row.setDetail(detail);
            row.setProofOk(proofOk ? 1 : 0);
            row.setIp(cut(ip, 64));
            row.setCreatedAt(LocalDateTime.now());
            logMapper.insert(row);
            ++recorded;
            if (userId != null) {
                deviceService.raiseDeviceRisk(userId, "integrity_" + kind,
                        file + " hash=" + (found == null ? "" : found) + " " + (detail == null ? "" : detail));
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("recorded", recorded);
        out.put("duplicates", duplicates);
        out.put("proof_ok", proofOk);
        return out;
    }

    private boolean existsRecent(Long userId, String file, String kind, String found, LocalDateTime cutoff) {
        LambdaQueryWrapper<ClientIntegrityLog> qw = new LambdaQueryWrapper<ClientIntegrityLog>()
                .eq(ClientIntegrityLog::getUserId, userId)
                .eq(ClientIntegrityLog::getFileName, file)
                .eq(ClientIntegrityLog::getKind, kind)
                .gt(ClientIntegrityLog::getCreatedAt, cutoff);
        if (found == null || found.isBlank()) {
            qw.isNull(ClientIntegrityLog::getFoundHash);
        } else {
            qw.eq(ClientIntegrityLog::getFoundHash, found);
        }
        Long count = logMapper.selectCount(qw);
        return count != null && count > 0;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseItems(String itemsJson) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (itemsJson == null || itemsJson.isBlank()) return out;
        try {
            Object parsed = json.readValue(itemsJson, List.class);
            if (parsed instanceof List<?> list) {
                for (Object item : list) {
                    if (out.size() >= MAX_ITEMS) break;
                    if (item instanceof Map<?, ?> map) {
                        out.add((Map<String, Object>) map);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("完整性上报 items 解析失败: {}", e.getMessage());
        }
        return out;
    }

    // ══ 管理端：策略维护 ═══════════════════════════════════════════

    public List<Map<String, Object>> listPolicies() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ClientIntegrityPolicy row : policyMapper.selectList(new LambdaQueryWrapper<ClientIntegrityPolicy>()
                .orderByAsc(ClientIntegrityPolicy::getId))) {
            out.add(policyView(row));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> upsertPolicy(Map<String, Object> body, String operator) {
        if (body == null) {
            throw new BusinessException("请求体不能为空", 400);
        }
        String file = str(body.get("file_name"));
        if (file == null || file.isBlank()) file = str(body.get("fileName"));
        file = file == null ? "" : file.trim();
        if (file.isEmpty() || file.length() > 128) {
            throw new BusinessException("file_name 不能为空且不超过 128 字符", 400);
        }
        if (file.contains("|") || file.contains(";") || file.contains("/") || file.contains("\\")) {
            throw new BusinessException("file_name 不能包含 | ; / \\", 400);
        }
        String modeRaw = str(body.get("mode"));
        String mode = "enforce".equalsIgnoreCase(modeRaw) ? "enforce" : "report";
        int allowUnknown = 1;
        Object allow = body.get("allow_unknown") != null ? body.get("allow_unknown") : body.get("allowUnknown");
        if (allow != null) {
            allowUnknown = truthy(allow) ? 1 : 0;
        }
        Object hashesRaw = body.get("hashes");
        String hashes = cleanHashes(hashesRaw instanceof List<?> list ? joinList(list) : str(hashesRaw));
        String note = cut(str(body.get("note")), 255);
        int enabled = 1;
        Object en = body.get("enabled");
        if (en != null && !truthy(en)) enabled = 0;

        ClientIntegrityPolicy row = policyMapper.selectOne(new LambdaQueryWrapper<ClientIntegrityPolicy>()
                .eq(ClientIntegrityPolicy::getFileName, file).last("LIMIT 1"));
        boolean insert = row == null;
        if (insert) {
            row = new ClientIntegrityPolicy();
            row.setFileName(file);
            row.setCreatedAt(LocalDateTime.now());
        }
        row.setMode(mode);
        row.setAllowUnknown(allowUnknown);
        row.setHashes(hashes);
        row.setNote(note);
        row.setEnabled(enabled);
        row.setUpdatedBy(cut(operator, 64));
        row.setUpdatedAt(LocalDateTime.now());
        if (insert) {
            policyMapper.insert(row);
        } else {
            policyMapper.updateById(row);
        }
        return policyView(row);
    }

    public Map<String, Object> deletePolicy(Long id) {
        ClientIntegrityPolicy row = policyMapper.selectById(id);
        if (row == null) throw new BusinessException("记录不存在", 404);
        policyMapper.deleteById(id);
        return Map.of("ok", true);
    }

    private Map<String, Object> policyView(ClientIntegrityPolicy row) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", row.getId());
        m.put("file_name", row.getFileName());
        m.put("mode", "enforce".equalsIgnoreCase(row.getMode()) ? "enforce" : "report");
        m.put("allow_unknown", row.getAllowUnknown() != null && row.getAllowUnknown() == 1 ? 1 : 0);
        m.put("hashes", row.getHashes() == null ? "" : row.getHashes());
        m.put("note", row.getNote() == null ? "" : row.getNote());
        m.put("enabled", row.getEnabled() != null && row.getEnabled() == 0 ? 0 : 1);
        m.put("updated_by", row.getUpdatedBy() == null ? "" : row.getUpdatedBy());
        m.put("created_at", row.getCreatedAt());
        m.put("updated_at", row.getUpdatedAt());
        return m;
    }

    // ══ 管理端：上报日志 ═══════════════════════════════════════════

    public Map<String, Object> listLogs(int page, int pageSize, String file, String kind) {
        LambdaQueryWrapper<ClientIntegrityLog> qw = new LambdaQueryWrapper<>();
        if (file != null && !file.isBlank()) qw.eq(ClientIntegrityLog::getFileName, file.trim());
        if (kind != null && !kind.isBlank()) qw.eq(ClientIntegrityLog::getKind, kind.trim());
        qw.orderByDesc(ClientIntegrityLog::getId);
        Page<ClientIntegrityLog> p = logMapper.selectPage(
                new Page<>(Math.max(1, page), Math.max(1, Math.min(200, pageSize))), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientIntegrityLog row : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", row.getId());
            m.put("user_id", row.getUserId());
            m.put("session_id", row.getSessionId());
            m.put("hwid", row.getHwid());
            m.put("file_name", row.getFileName());
            m.put("found_hash", row.getFoundHash());
            m.put("kind", row.getKind());
            m.put("detail", row.getDetail());
            m.put("proof_ok", row.getProofOk() != null && row.getProofOk() == 1 ? 1 : 0);
            m.put("ip", row.getIp());
            m.put("created_at", row.getCreatedAt());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", p.getCurrent());
        out.put("page_size", p.getSize());
        return out;
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static boolean truthy(Object o) {
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s) || "yes".equalsIgnoreCase(s);
    }

    private static String joinList(List<?> list) {
        StringBuilder sb = new StringBuilder();
        for (Object o : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(o == null ? "" : String.valueOf(o));
        }
        return sb.toString();
    }

    /** 只保留合法的 64 位小写 hex，去重，逗号分隔 */
    private static String cleanHashes(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String part : raw.split("[,;\\s]+")) {
            String h = part.trim().toLowerCase(Locale.ROOT);
            if (h.length() != 64 || !h.matches("[0-9a-f]{64}")) continue;
            if (!seen.add(h)) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(h);
        }
        return sb.toString();
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }
}
