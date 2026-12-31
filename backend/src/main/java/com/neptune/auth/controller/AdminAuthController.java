package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理员认证接口。
 *
 * POST /api/v1/admin/auth/login     登录
 * GET  /api/v1/admin/auth/me        当前管理员信息
 * POST /api/v1/admin/auth/password  修改自己的密码
 */
@RestController
@RequestMapping("/api/v1/admin/auth")
public class AdminAuthController {

    private final AdminAuthService authService;

    public AdminAuthController(AdminAuthService authService) {
        this.authService = authService;
    }

    private static Long adminId(HttpServletRequest request) {
        Object v = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    private static String clientIp(HttpServletRequest request) {
        return ClientIpUtils.ipv4(request);
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String username = body.get("username") == null ? "" : String.valueOf(body.get("username"));
        String password = body.get("password") == null ? "" : String.valueOf(body.get("password"));
        return authService.login(username, password, clientIp(request));
    }

    /** 登录第二步：提交 2FA 验证码 / 恢复码 */
    @PostMapping("/login/2fa")
    public Map<String, Object> login2fa(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String challengeId = body.get("challenge_id") == null ? "" : String.valueOf(body.get("challenge_id"));
        String code = body.get("code") == null ? null : String.valueOf(body.get("code"));
        String recovery = body.get("recovery_code") == null ? null : String.valueOf(body.get("recovery_code"));
        return authService.login2fa(challengeId, code, recovery, clientIp(request));
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        return authService.me(adminId(request));
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        String oldPwd = body.get("old_password") == null ? "" : String.valueOf(body.get("old_password"));
        String newPwd = body.get("new_password") == null ? "" : String.valueOf(body.get("new_password"));
        authService.changePassword(adminId(request), oldPwd, newPwd);
        return Map.of("ok", true);
    }

    // ══ 2FA 绑定 / 关闭（登录状态下）═════════════════════════════

    @PostMapping("/2fa/setup")
    public Map<String, Object> setup2fa(HttpServletRequest request) {
        Long id = adminId(request);
        Object name = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return authService.begin2fa(id, name == null ? "admin" : String.valueOf(name));
    }

    @PostMapping("/2fa/enable")
    public Map<String, Object> enable2fa(@RequestBody Map<String, Object> body) {
        String token = body.get("setup_token") == null ? "" : String.valueOf(body.get("setup_token"));
        String code = body.get("code") == null ? "" : String.valueOf(body.get("code"));
        return authService.confirm2fa(token, code);
    }

    @PostMapping("/2fa/disable")
    public Map<String, Object> disable2fa(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String code = body.get("code") == null ? "" : String.valueOf(body.get("code"));
        boolean ok = authService.disable2fa(adminId(request), code);
        if (!ok) throw new BusinessException("验证码不正确", 400);
        return Map.of("ok", true);
    }
}
