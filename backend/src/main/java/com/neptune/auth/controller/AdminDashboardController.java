package com.neptune.auth.controller;

import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminDashboardService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端平台总览。
 *
 * GET /api/v1/admin/dashboard
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminDashboardController {

    private final AdminDashboardService service;

    public AdminDashboardController(AdminDashboardService service) {
        this.service = service;
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(HttpServletRequest request) {
        // 拦截器已校验令牌，这里只确认身份存在
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new com.neptune.auth.common.BusinessException("未登录", 401);
        }
        return service.overview();
    }
}
