package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.service.AgentAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 代理商认证接口。
 *
 * POST /api/v1/agent/login       登录
 * POST /api/v1/agent/logout      登出
 * GET  /api/v1/agent/me          当前代理商
 * POST /api/v1/agent/password    修改密码
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentAuthController {

    private final AgentAuthService authService;

    public AgentAuthController(AgentAuthService authService) {
        this.authService = authService;
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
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
        String username = String.valueOf(body.getOrDefault("username", ""));
        String password = String.valueOf(body.getOrDefault("password", ""));
        return authService.login(username, password, clientIp(request));
    }

    /** 登录第二步：提交 2FA 验证码 / 恢复码 */
    @PostMapping("/login/2fa")
    public Map<String, Object> login2fa(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String challengeId = String.valueOf(body.getOrDefault("challenge_id", ""));
        String code = body.get("code") == null ? null : String.valueOf(body.get("code"));
        String recovery = body.get("recovery_code") == null ? null : String.valueOf(body.get("recovery_code"));
        return authService.login2fa(challengeId, code, recovery, clientIp(request));
    }

    @PostMapping("/logout")
    public Map<String, Object> logout() {
        // JWT 无状态，前端删除 token 即可
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        return authService.me(agentId(request));
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        String oldPwd = String.valueOf(body.getOrDefault("old_password", ""));
        String newPwd = String.valueOf(body.getOrDefault("new_password", ""));
        authService.changePassword(agentId(request), oldPwd, newPwd);
        return Map.of("ok", true);
    }

    // ══ 2FA 绑定 / 关闭（登录状态下）═════════════════════════════

    @PostMapping("/2fa/setup")
    public Map<String, Object> setup2fa(HttpServletRequest request) {
        Long id = agentId(request);
        var me = authService.me(id);
        return authService.begin2fa(id, String.valueOf(me.get("username")));
    }

    @PostMapping("/2fa/enable")
    public Map<String, Object> enable2fa(@RequestBody Map<String, Object> body) {
        String token = String.valueOf(body.getOrDefault("setup_token", ""));
        String code = String.valueOf(body.getOrDefault("code", ""));
        return authService.confirm2fa(token, code);
    }

    /** 关闭 2FA（需当前 TOTP） */
    @PostMapping("/2fa/disable")
    public Map<String, Object> disable2fa(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String code = String.valueOf(body.getOrDefault("code", ""));
        boolean ok = authService.disable2fa(agentId(request), code);
        if (!ok) throw new BusinessException("验证码不正确", 400);
        return Map.of("ok", true);
    }
}
