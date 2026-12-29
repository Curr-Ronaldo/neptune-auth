package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.ClientEnvGuardService;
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
 * 管理端：环境检测（高危软件规则 / 上报记录 / 白名单 / 开关）。
 * <pre>
 * GET    /api/v1/admin/env-rules                       规则列表
 * POST   /api/v1/admin/env-rules                       新增/按 id 更新
 * DELETE /api/v1/admin/env-rules/{id}                  删除规则
 * GET    /api/v1/admin/env-reports?username=&hwid=&banned=&page=&page_size=  上报记录（封禁证据）
 * GET    /api/v1/admin/env-whitelist                   白名单
 * POST   /api/v1/admin/env-whitelist                   加白名单 {hwid, note}
 * DELETE /api/v1/admin/env-whitelist/{id}              删白名单
 * GET    /api/v1/admin/env-settings                    开关
 * POST   /api/v1/admin/env-settings                    保存开关
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminEnvController {

    private final ClientEnvGuardService service;

    public AdminEnvController(ClientEnvGuardService service) {
        this.service = service;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
    }

    @GetMapping("/env-rules")
    public Map<String, Object> rules(HttpServletRequest request) {
        requireAdmin(request);
        var items = service.listRules();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    @PostMapping("/env-rules")
    public Map<String, Object> saveRule(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", service.upsertRule(body));
        return out;
    }

    @DeleteMapping("/env-rules/{id}")
    public Map<String, Object> deleteRule(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.deleteRule(id);
    }

    @GetMapping("/env-reports")
    public Map<String, Object> reports(@RequestParam(required = false) String username,
                                       @RequestParam(required = false) String hwid,
                                       @RequestParam(required = false) String banned,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "30") int pageSize,
                                       HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.putAll(service.listReports(page, pageSize, username, hwid, banned));
        return out;
    }

    @GetMapping("/env-whitelist")
    public Map<String, Object> whitelist(HttpServletRequest request) {
        requireAdmin(request);
        var items = service.listWhitelist();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    @PostMapping("/env-whitelist")
    public Map<String, Object> addWhitelist(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        requireAdmin(request);
        Object adminId = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        String hwid = body == null || body.get("hwid") == null ? null : String.valueOf(body.get("hwid"));
        String ruleType = body == null || body.get("rule_type") == null ? null : String.valueOf(body.get("rule_type"));
        String rulePattern = body == null || body.get("rule_pattern") == null ? null : String.valueOf(body.get("rule_pattern"));
        String note = body == null || body.get("note") == null ? null : String.valueOf(body.get("note"));
        return service.addWhitelist(hwid, ruleType, rulePattern, note,
                adminId == null ? "" : String.valueOf(adminId));
    }

    @DeleteMapping("/env-whitelist/{id}")
    public Map<String, Object> deleteWhitelist(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.deleteWhitelist(id);
    }

    @GetMapping("/env-settings")
    public Map<String, Object> settings(HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.putAll(service.getSettings());
        return out;
    }

    @PostMapping("/env-settings")
    public Map<String, Object> saveSettings(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        requireAdmin(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.putAll(service.saveSettings(body));
        return out;
    }
}
