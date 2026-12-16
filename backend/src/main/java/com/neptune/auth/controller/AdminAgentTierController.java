package com.neptune.auth.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AgentTierService;
import com.neptune.auth.service.PricingScopeService;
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
    private final PricingScopeService pricingScope;
    private final com.neptune.auth.mapper.AgentMapper agentMapper;

    public AdminAgentTierController(AgentTierService service, PricingScopeService pricingScope,
                                    com.neptune.auth.mapper.AgentMapper agentMapper) {
        this.service = service;
        this.pricingScope = pricingScope;
        this.agentMapper = agentMapper;
    }

    /** 代理线列表：平台默认 + 每个总代理自己的一条线（含该线基准单价） */
    @GetMapping("/lines")
    public Map<String, Object> lines(HttpServletRequest request) {
        requireAdmin(request);
        java.math.BigDecimal platform = pricingScope.platformBasePrice();
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("root_id", 0L);
        base.put("name", "平台默认（作者端）");
        base.put("base_unit_price", platform);
        base.put("is_platform", true);
        out.add(base);

        com.neptune.auth.domain.entity.Agent superAdmin = agentMapper.selectOne(
                new LambdaQueryWrapper<com.neptune.auth.domain.entity.Agent>()
                        .eq(com.neptune.auth.domain.entity.Agent::getUsername, "admin").last("LIMIT 1"));
        java.util.List<com.neptune.auth.domain.entity.Agent> agents = superAdmin == null ? List.of()
                : agentMapper.selectList(new LambdaQueryWrapper<com.neptune.auth.domain.entity.Agent>()
                        .eq(com.neptune.auth.domain.entity.Agent::getParentId, superAdmin.getId())
                        .orderByAsc(com.neptune.auth.domain.entity.Agent::getId));
        for (com.neptune.auth.domain.entity.Agent a : agents) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("root_id", a.getId());
            m.put("name", a.getUsername());
            m.put("base_unit_price", pricingScope.basePriceFor(a.getId()));
            m.put("has_line", pricingScope.lineOf(a.getId()) != 0L);
            m.put("is_platform", false);
            out.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("items", out);
        res.put("platform_base_unit_price", platform);
        return res;
    }

    /** 设置某条线的基准单价（不得低于平台价） */
    @PostMapping("/lines/price")
    public Map<String, Object> saveLinePrice(@RequestBody Map<String, Object> body,
                                             HttpServletRequest request) {
        requireAdmin(request);
        Long rootId = null;
        Object rawRoot = body.get("root_id");
        if (rawRoot != null) {
            try { rootId = Long.valueOf(String.valueOf(rawRoot)); } catch (NumberFormatException ignored) { }
        }
        java.math.BigDecimal price = null;
        Object rawPrice = body.get("base_unit_price");
        if (rawPrice != null) {
            try { price = new java.math.BigDecimal(String.valueOf(rawPrice)); } catch (NumberFormatException ignored) { }
        }
        com.neptune.auth.domain.entity.AgentLine saved =
                pricingScope.saveLinePrice(rootId, price, "admin");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("root_id", saved.getRootAgentId());
        out.put("base_unit_price", saved.getBaseUnitPrice());
        return out;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录或会话已过期", 401);
        }
    }

    @GetMapping
    public Map<String, Object> list(
            @org.springframework.web.bind.annotation.RequestParam(value = "root_id", required = false)
            Long rootId,
            HttpServletRequest request) {
        requireAdmin(request);
        List<Map<String, Object>> items = service.list(rootId == null ? 0L : rootId);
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

        Long rootId = null;
        Object rawRoot = body.get("root_id");
        if (rawRoot != null) {
            try { rootId = Long.valueOf(String.valueOf(rawRoot)); } catch (NumberFormatException ignored) { }
        }
        Object raw = body.get("items");
        if (raw instanceof List<?> list) {
            return wrap(service.saveAll((List<Map<String, Object>>) list, rootId));
        }
        // 单条保存
        return wrap(service.saveAll(List.of(body), rootId));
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