package com.neptune.auth.controller;

import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AgentPermissionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 作者端：分配代理权限（页面 + 操作）。
 *
 * GET  /api/v1/admin/permissions/catalog        权限目录（抽屉渲染用）
 * GET  /api/v1/admin/agents/{id}/permissions    某代理当前权限
 * POST /api/v1/admin/agents/{id}/permissions    保存 { perms: ["cards:view", ...] }
 * POST /api/v1/admin/agents/{id}/permissions/reset  恢复为"未配置=默认全部"
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminAgentPermissionController {

    private final AgentPermissionService permService;

    public AdminAgentPermissionController(AgentPermissionService permService) {
        this.permService = permService;
    }

    private static String operator(HttpServletRequest request) {
        Object v = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? "admin" : String.valueOf(v);
    }

    @GetMapping("/permissions/catalog")
    public Map<String, Object> catalog() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groups", permService.catalog());
        out.put("all_keys", permService.allKeys());
        return out;
    }

    @GetMapping("/agents/{id}/permissions")
    public Map<String, Object> granted(@PathVariable Long id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("catalog", permService.catalog());
        out.put("granted", permService.granted(id));
        out.put("is_default", permService.isDefault(id));
        return out;
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/agents/{id}/permissions")
    public Map<String, Object> save(@PathVariable Long id,
                                    @RequestBody Map<String, Object> body,
                                    HttpServletRequest request) {
        List<String> perms = new ArrayList<>();
        Object raw = body.get("perms");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    perms.add(String.valueOf(o));
                }
            }
        }
        return permService.save(id, perms, operator(request));
    }

    @PostMapping("/agents/{id}/permissions/reset")
    public Map<String, Object> reset(@PathVariable Long id) {
        return permService.reset(id);
    }
}
