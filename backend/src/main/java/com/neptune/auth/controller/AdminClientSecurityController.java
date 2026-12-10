package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminSystemService;
import com.neptune.auth.service.ClientSecurityService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端：客户端安全（黑名单 / 会话 / 登录日志）。
 *
 * GET  /api/v1/admin/client-bans              黑名单列表
 * POST /api/v1/admin/client-bans              加入黑名单
 * POST /api/v1/admin/client-bans/{id}/delete  解除
 * GET  /api/v1/admin/client-sessions          在线会话
 * POST /api/v1/admin/client-sessions/{id}/kick 踢下线
 * POST /api/v1/admin/client-sessions/user/{uid}/kick 踢该用户全部
 * GET  /api/v1/admin/client-logins            登录日志
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminClientSecurityController {

    private final ClientSecurityService service;
    private final AdminSystemService systemService;

    public AdminClientSecurityController(ClientSecurityService service,
                                         AdminSystemService systemService) {
        this.service = service;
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

    // ══ 黑名单 ═════════════════════════════════════════════════════

    @GetMapping("/client-bans")
    public Map<String, Object> bans(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String type,
                                    @RequestParam(required = false) String keyword,
                                    HttpServletRequest r) {
        adminId(r);
        return service.bans(page, pageSize, type, keyword);
    }

    @PostMapping("/client-bans")
    public Map<String, Object> addBan(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        String type = str(body.get("type"));
        String value = str(body.get("value"));
        String reason = str(body.get("reason"));
        Integer days = intVal(body.get("days"));

        Map<String, Object> res = service.addBan(
                type == null || type.isBlank() ? "hwid" : type, value, reason, days, adminName(r));

        systemService.audit(aid, adminName(r), "ban.add",
                type + ":" + value, null, reason, ip(r));
        return res;
    }

    @PostMapping("/client-bans/{id}/delete")
    public Map<String, Object> removeBan(@PathVariable Long id, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = service.removeBan(id);
        systemService.audit(aid, adminName(r), "ban.remove", "#" + id, null, null, ip(r));
        return res;
    }

    // ══ 会话 ═══════════════════════════════════════════════════════

    @GetMapping("/client-sessions")
    public Map<String, Object> sessions(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                        @RequestParam(name = "include_kicked", defaultValue = "false") boolean includeKicked,
                                        HttpServletRequest r) {
        adminId(r);
        return service.sessions(page, pageSize, includeKicked);
    }

    @PostMapping("/client-sessions/{id}/kick")
    public Map<String, Object> kick(@PathVariable Long id,
                                    @RequestBody(required = false) Map<String, Object> body,
                                    HttpServletRequest r) {
        Long aid = adminId(r);
        String reason = body == null ? null : str(body.get("reason"));
        Map<String, Object> res = service.kick(id, reason);
        systemService.audit(aid, adminName(r), "session.kick", "#" + id, null, reason, ip(r));
        return res;
    }

    @PostMapping("/client-sessions/user/{uid}/kick")
    public Map<String, Object> kickUser(@PathVariable Long uid,
                                        @RequestBody(required = false) Map<String, Object> body,
                                        HttpServletRequest r) {
        Long aid = adminId(r);
        String reason = body == null ? null : str(body.get("reason"));
        Map<String, Object> res = service.kickUser(uid, reason);
        systemService.audit(aid, adminName(r), "session.kickUser", "user#" + uid,
                null, "kicked=" + res.get("kicked"), ip(r));
        return res;
    }

    @PostMapping("/client-sessions/cleanup")
    public Map<String, Object> cleanup(HttpServletRequest r) {
        adminId(r);
        return Map.of("ok", true, "cleaned", service.cleanup());
    }

    // ══ 登录日志 ═══════════════════════════════════════════════════

    @GetMapping("/client-logins")
    public Map<String, Object> logins(@RequestParam(defaultValue = "1") int page,
                                      @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) String result,
                                      HttpServletRequest r) {
        adminId(r);
        return service.loginLogs(page, pageSize, keyword, result);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
