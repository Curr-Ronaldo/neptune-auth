package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AgentLoginLockService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理端：账号安全（锁定列表 / 解除锁定 / 登录失败记录）。
 *
 * GET  /api/v1/admin/security/locks             当前锁定账号
 * POST /api/v1/admin/security/locks/unlock      解除锁定
 * GET  /api/v1/admin/security/login-attempts    最近登录失败记录
 */
@RestController
@RequestMapping("/api/v1/admin/security")
public class AdminSecurityController {

    private final AgentLoginLockService lockService;

    public AdminSecurityController(AgentLoginLockService lockService) {
        this.lockService = lockService;
    }

    private static void requireAdmin(HttpServletRequest r) {
        if (r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
        // 白名单：仅 superadmin 角色或默认 admin 账号可操作解封 / 查看安全数据
        Object role = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ROLE);
        Object name = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        boolean superadmin = role != null && "superadmin".equals(String.valueOf(role));
        boolean defaultAdmin = name != null && "admin".equals(String.valueOf(name));
        if (!superadmin && !defaultAdmin) {
            throw new BusinessException("无权操作账号安全", 403);
        }
    }

    @GetMapping("/locks")
    public Map<String, Object> locks(HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", lockService.listLocks());
        return out;
    }

    @PostMapping("/locks/unlock")
    public Map<String, Object> unlock(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        requireAdmin(request);
        String type = body.get("account_type") == null ? "" : String.valueOf(body.get("account_type"));
        long id;
        try {
            id = Long.parseLong(String.valueOf(body.get("account_id")));
        } catch (NumberFormatException e) {
            throw new BusinessException("account_id 无效", 400);
        }
        if (!"agent".equals(type) && !"admin".equals(type)) {
            throw new BusinessException("account_type 无效", 400);
        }
        lockService.unlock(type, id);
        return Map.of("ok", true);
    }

    @GetMapping("/login-attempts")
    public Map<String, Object> attempts(HttpServletRequest request,
                                        @RequestParam(defaultValue = "50") int limit) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", lockService.listAttempts(limit));
        return out;
    }
}
