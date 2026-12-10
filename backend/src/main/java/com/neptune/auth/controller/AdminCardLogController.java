package com.neptune.auth.controller;

import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.ClientCardLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端：卡密日志。
 *
 * GET /api/v1/admin/card-logs        卡密日志列表
 * GET /api/v1/admin/card-logs/stats  各动作条数
 */
@RestController
@RequestMapping("/api/v1/admin/card-logs")
public class AdminCardLogController {

    private final ClientCardLogService service;

    public AdminCardLogController(ClientCardLogService service) {
        this.service = service;
    }

    private static void requireAdmin(HttpServletRequest r) {
        if (r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new com.neptune.auth.common.BusinessException("未登录", 401);
        }
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(name = "card_code", required = false) String cardCode,
                                    @RequestParam(required = false) String action,
                                    @RequestParam(required = false) String source,
                                    @RequestParam(required = false) String result,
                                    @RequestParam(name = "user_id", required = false) Long userId,
                                    @RequestParam(required = false) String from,
                                    @RequestParam(required = false) String to,
                                    HttpServletRequest request) {
        requireAdmin(request);
        return service.list(page, pageSize, keyword, cardCode, action, source, userId, from, to, result);
    }

    @GetMapping("/stats")
    public Map<String, Object> stats(@RequestParam(name = "user_id", required = false) Long userId,
                                     HttpServletRequest request) {
        requireAdmin(request);
        return service.stats(userId);
    }
}
