package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminConfigService;
import com.neptune.auth.service.ClientMetaService;
import com.neptune.auth.service.AdminSystemService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端：系统设置 / 公告推送 / 风控预警 / 补偿发放。
 *
 * GET  /api/v1/admin/settings              读设置
 * POST /api/v1/admin/settings              存设置
 * GET  /api/v1/admin/notices               公告列表
 * POST /api/v1/admin/notices               发布公告
 * POST /api/v1/admin/notices/{id}/delete   删除公告
 * GET  /api/v1/admin/risk                  预警列表
 * POST /api/v1/admin/risk/{id}/handle      标记已处理
 * GET  /api/v1/admin/compensations         补偿记录
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminConfigController {

    private final AdminConfigService configService;
    private final ClientMetaService metaService;
    private final AdminSystemService systemService;

    public AdminConfigController(AdminConfigService configService,
                                 AdminSystemService systemService, ClientMetaService metaService) {
        this.metaService = metaService;
        this.configService = configService;
        this.systemService = systemService;
    }

    private static Long adminId(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        if (v == null) throw new BusinessException("未登录", 401);
        return (Long) v;
    }

    private static String adminName(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? "admin" : String.valueOf(v);
    }

    private static String ip(HttpServletRequest r) {
        String xff = r.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int c = xff.indexOf(',');
            return c > 0 ? xff.substring(0, c).trim() : xff.trim();
        }
        return r.getRemoteAddr();
    }

    // ══ 系统设置 ═══════════════════════════════════════════════════

    @GetMapping("/settings")
    public Map<String, Object> settings(HttpServletRequest r) {
        adminId(r);
        Map<String, Object> out = configService.settings();
        // 附带「实际生效值」：会话时长不足心跳间隔两倍时后端会自动抬高，
        // 面板只显示配置值会误导，所以把算完的结果也一并给出。
        out.put("_effective_heartbeat_seconds", metaService.heartbeatIntervalMs() / 1000L);
        out.put("_effective_session_ttl_seconds", metaService.sessionTtlSeconds());
        out.put("_effective_online_window_seconds", metaService.onlineWindowSeconds());
        return out;
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/settings")
    public Map<String, Object> saveSettings(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        Object raw = body.get("values");
        Map<String, Object> values = raw instanceof Map ? (Map<String, Object>) raw : body;
        Map<String, Object> res = configService.saveSettings(values);
        // 立刻让 /version 用上新值，不然要等 60 秒缓存过期
        metaService.invalidateCache();
        systemService.audit(aid, adminName(r), "settings.save", "system", null,
                "keys=" + values.keySet(), ip(r));
        return res;
    }

    // ══ 公告 ═══════════════════════════════════════════════════════

    @GetMapping("/notices")
    public Map<String, Object> notices(@RequestParam(defaultValue = "50") int limit,
                                       HttpServletRequest r) {
        adminId(r);
        return configService.notices(limit);
    }

    @PostMapping("/notices")
    public Map<String, Object> publishNotice(@RequestBody Map<String, Object> body,
                                             HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = configService.publishNotice(
                str(body.get("title")), str(body.get("content")),
                str(body.get("target")), str(body.get("priority")),
                aid, adminName(r));
        systemService.audit(aid, adminName(r), "notice.publish",
                str(body.get("title")), null, str(body.get("target")), ip(r));
        return res;
    }

    @PostMapping("/notices/{id}/delete")
    public Map<String, Object> deleteNotice(@PathVariable Long id, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = configService.deleteNotice(id);
        systemService.audit(aid, adminName(r), "notice.delete", "#" + id, null, null, ip(r));
        return res;
    }

    // ══ 风控 ═══════════════════════════════════════════════════════

    @GetMapping("/risk")
    public Map<String, Object> risk(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) Boolean handled,
                                    HttpServletRequest r) {
        adminId(r);
        return configService.riskAlerts(page, pageSize, handled);
    }

    @PostMapping("/risk/{id}/handle")
    public Map<String, Object> handleRisk(@PathVariable Long id, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = configService.handleRisk(id, aid);
        systemService.audit(aid, adminName(r), "risk.handle", "#" + id, null, "handled", ip(r));
        return res;
    }

    // ══ 补偿记录 ═══════════════════════════════════════════════════

    @GetMapping("/compensations")
    public Map<String, Object> compensations(@RequestParam(defaultValue = "50") int limit,
                                             HttpServletRequest r) {
        adminId(r);
        return configService.compensations(limit);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
