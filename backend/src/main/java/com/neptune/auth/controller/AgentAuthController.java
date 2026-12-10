package com.neptune.auth.controller;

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
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isBlank()) {
            int comma = ip.indexOf(',');
            return comma > 0 ? ip.substring(0, comma).trim() : ip.trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isBlank()) {
            return ip.trim();
        }
        return request.getRemoteAddr();
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String username = String.valueOf(body.getOrDefault("username", ""));
        String password = String.valueOf(body.getOrDefault("password", ""));
        return authService.login(username, password, clientIp(request));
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
}
