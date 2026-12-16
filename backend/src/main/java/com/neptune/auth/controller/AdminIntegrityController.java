package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.ClientIntegrityService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理端：客户端运行库完整性策略（在线改，客户端启动/心跳时拉取）+ 上报日志。
 * <pre>
 * GET    /api/v1/admin/integrity-policies              策略列表
 * POST   /api/v1/admin/integrity-policies              新增/按 file_name 更新
 * DELETE /api/v1/admin/integrity-policies/{id}         删除
 * GET    /api/v1/admin/integrity-logs?file=&kind=&page=&page_size=  上报日志
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminIntegrityController {

    private final ClientIntegrityService service;

    public AdminIntegrityController(ClientIntegrityService service) {
        this.service = service;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
    }

    @GetMapping("/integrity-policies")
    public Map<String, Object> list(HttpServletRequest request) {
        requireAdmin(request);
        var items = service.listPolicies();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    @PostMapping("/integrity-policies")
    public Map<String, Object> save(@RequestBody Map<String, Object> body,
                                    HttpServletRequest request) {
        requireAdmin(request);
        Object adminId = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", service.upsertPolicy(body, adminId == null ? "" : String.valueOf(adminId)));
        return out;
    }

    @DeleteMapping("/integrity-policies/{id}")
    public Map<String, Object> delete(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.deletePolicy(id);
    }

    @GetMapping("/integrity-logs")
    public Map<String, Object> logs(@RequestParam(required = false) String file,
                                    @RequestParam(required = false) String kind,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "50") int pageSize,
                                    HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.putAll(service.listLogs(page, pageSize, file, kind));
        return out;
    }
}
