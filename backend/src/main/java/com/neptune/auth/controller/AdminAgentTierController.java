package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AgentTierService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端代理等级档位。
 *
 * GET  /api/v1/admin/agent-tiers    全部档位
 * POST /api/v1/admin/agent-tiers    全量保存（也可单条）
 * POST /api/v1/admin/agent-tiers/delete  删除档位
 */
@RestController
@RequestMapping("/api/v1/admin/agent-tiers")
public class AdminAgentTierController {

    private final AgentTierService service;

    public AdminAgentTierController(AgentTierService service) {
        this.service = service;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录或会话已过期", 401);
        }
    }

    @GetMapping
    public Map<String, Object> list(HttpServletRequest request) {
        requireAdmin(request);
        List<Map<String, Object>> items = service.list();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    @SuppressWarnings("unchecked")
    @PostMapping
    public Map<String, Object> save(@RequestBody Map<String, Object> body,
                                    HttpServletRequest request) {
        requireAdmin(request);

        Object raw = body.get("items");
        if (raw instanceof List<?> list) {
            return wrap(service.saveAll((List<Map<String, Object>>) list));
        }
        // 单条保存
        return wrap(service.saveAll(List.of(body)));
    }

    @PostMapping("/delete")
    public Map<String, Object> delete(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);

        Long id = null;
        Integer level = null;
        Object rawId = body.get("id");
        Object rawLevel = body.get("level");
        if (rawId != null) {
            try { id = Long.valueOf(String.valueOf(rawId)); } catch (NumberFormatException ignored) { }
        }
        if (rawLevel != null) {
            try { level = Integer.valueOf(String.valueOf(rawLevel)); } catch (NumberFormatException ignored) { }
        }
        if (id == null && level == null) {
            throw new BusinessException("请指定要删除的档位", 400);
        }

        service.delete(id, level);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("total", service.list().size());
        return out;
    }

    private static Map<String, Object> wrap(List<Map<String, Object>> items) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }
}