package com.neptune.auth.config;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.service.AdminTokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 管理员认证拦截器：校验 /api/v1/admin/** 上的令牌。
 *
 * 放行：/api/v1/admin/auth/login
 * 通过后写入 ATTR_ADMIN_ID / ATTR_ADMIN_NAME / ATTR_ADMIN_ROLE
 */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    public static final String ATTR_ADMIN_ID = "adminId";
    public static final String ATTR_ADMIN_NAME = "adminName";
    public static final String ATTR_ADMIN_ROLE = "adminRole";

    private final AdminTokenService tokenService;

    public AdminAuthInterceptor(AdminTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (path.startsWith("/api/v1/admin/auth/login")) {
            return true;
        }

        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new BusinessException("未登录", 401);
        }
        String token = auth.substring(7).trim();
        AdminTokenService.Payload payload = tokenService.verify(token);
        if (payload == null) {
            throw new BusinessException("登录已过期，请重新登录", 401);
        }

        request.setAttribute(ATTR_ADMIN_ID, payload.adminId());
        request.setAttribute(ATTR_ADMIN_NAME, payload.username());
        request.setAttribute(ATTR_ADMIN_ROLE, payload.role());
        return true;
    }
}
