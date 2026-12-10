package com.neptune.auth.controller;

import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminLogCenterService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 日志中心（作者端）。
 *
 * GET  /api/v1/admin/logs/types                 全部日志类型
 * GET  /api/v1/admin/logs/{type}                分页查询（keyword / result / user_id）
 * POST /api/v1/admin/logs/release               登记一条版本发布（自动更新/网盘）
 * POST /api/v1/admin/logs/release/{id}/current  标记当前线上版本
 */
@RestController
@RequestMapping("/api/v1/admin/logs")
public class AdminLogCenterController {

    private final AdminLogCenterService service;

    public AdminLogCenterController(AdminLogCenterService service) {
        this.service = service;
    }

    private static String operator(HttpServletRequest request) {
        Object v = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? "admin" : String.valueOf(v);
    }

    @GetMapping("/types")
    public Map<String, Object> types() {
        return Map.of("items", service.types());
    }

    @GetMapping("/{type}")
    public Map<String, Object> page(@PathVariable String type,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String result,
                                    @RequestParam(name = "user_id", required = false) Long userId) {
        return service.page(type, page, pageSize, keyword, result, userId);
    }

    @PostMapping("/release")
    public Map<String, Object> recordRelease(@RequestBody Map<String, Object> body,
                                             HttpServletRequest request) {
        Object size = body.get("file_size");
        Long fileSize = null;
        if (size != null) {
            try {
                fileSize = new BigDecimal(String.valueOf(size).trim()).longValue();
            } catch (NumberFormatException ignored) {
                fileSize = null;
            }
        }
        return service.recordRelease(
                str(body.get("version")),
                str(body.get("channel")),
                str(body.get("file_name")),
                str(body.get("file_url")),
                fileSize,
                str(body.get("result")),
                str(body.get("note")),
                operator(request));
    }

    @PostMapping("/release/{id}/current")
    public Map<String, Object> setCurrent(@PathVariable Long id) {
        return service.setCurrent(id);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }
}
