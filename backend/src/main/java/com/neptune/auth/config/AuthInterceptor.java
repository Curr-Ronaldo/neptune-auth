package com.neptune.auth.config;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.service.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 认证拦截器：校验 Authorization: Bearer {token}，
 * 通过后把当前代理商 ID 写入 request attribute 供 Controller 取用。
 *
 * 放行路径：/api/v1/agent/login、/api/v1/client/**（客户端校验走卡密自身，不用令牌）
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String ATTR_AGENT_ID = "agentId";
    public static final String ATTR_AGENT_NAME = "agentName";

    private final TokenService tokenService;

    public AuthInterceptor(TokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (path.startsWith("/api/v1/agent/login") || path.startsWith("/api/v1/client/")) {
            return true;
        }

        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new BusinessException("未登录", 401);
        }
        String token = auth.substring(7).trim();
        TokenService.Payload payload = tokenService.verify(token);
        if (payload == null) {
            throw new BusinessException("登录已过期，请重新登录", 401);
        }

        request.setAttribute(ATTR_AGENT_ID, payload.agentId());
        request.setAttribute(ATTR_AGENT_NAME, payload.username());
        return true;
    }
}
