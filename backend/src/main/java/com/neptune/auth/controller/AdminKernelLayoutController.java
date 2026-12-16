package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.KernelLayoutService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端：内核布局表维护（沿用现有 /api/v1/admin/** 管理员令牌鉴权）。
 * <pre>
 * GET    /api/v1/admin/kernel-layouts?q=          列表/搜索
 * POST   /api/v1/admin/kernel-layouts             新增或按 GUID+Age 更新一条
 * POST   /api/v1/admin/kernel-layouts/import      批量导入 {records:[...]}
 * DELETE /api/v1/admin/kernel-layouts/{id}        删除
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminKernelLayoutController {

    private final KernelLayoutService service;

    public AdminKernelLayoutController(KernelLayoutService service) {
        this.service = service;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
    }

    @GetMapping("/kernel-layouts")
    public Map<String, Object> list(@RequestParam(required = false) String q,
                                    HttpServletRequest request) {
        requireAdmin(request);
        List<?> items = service.list(q);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    @PostMapping("/kernel-layouts")
    public Map<String, Object> save(@RequestBody Map<String, Object> body,
                                    HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", service.upsert(body));
        return out;
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/kernel-layouts/import")
    public Map<String, Object> importRecords(@RequestBody Map<String, Object> body,
                                             HttpServletRequest request) {
        requireAdmin(request);
        Object raw = body == null ? null : body.get("records");
        if (!(raw instanceof List<?> list)) {
            throw new BusinessException("records 必须是数组", 400);
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                records.add((Map<String, Object>) map);
            }
        }
        int imported = service.importRecords(records);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("imported", imported);
        return out;
    }

    @DeleteMapping("/kernel-layouts/{id}")
    public Map<String, Object> delete(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        service.delete(id);
        return Map.of("ok", true);
    }
}
