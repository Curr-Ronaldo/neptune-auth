package com.neptune.auth.controller;

import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.service.AgentSubAgentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 代理端：发展下级代理 + 给下级划拨额度。
 *
 * GET  /api/v1/agent/sub-agents                    我的直接下级
 * POST /api/v1/agent/sub-agents                    创建下级 {username,password,unit_price,max_batch}
 * POST /api/v1/agent/sub-agents/{id}/unlock-login
 * POST /api/v1/agent/sub-agents/{id}/toggle         启用/停用直接下级 {enabled}
 * POST /api/v1/agent/sub-agents/{id}/transfer      给下级划拨 {amount,note}（扣自己余额）
 * POST /api/v1/agent/sub-agents/{id}/price         调整下级提卡价 {unit_price}
 * POST /api/v1/agent/sub-agents/{id}/reset-password 重置直接下级密码 {password}
 * POST /api/v1/agent/sub-agents/{id}/limits        调整单批制卡上限 {max_batch}
 * GET  /api/v1/agent/sub-agents/{id}/detail         直接下级详情
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentSubAgentController {

    private final AgentSubAgentService subService;

    public AgentSubAgentController(AgentSubAgentService subService) {
        this.subService = subService;
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
        if (v == null) {
            throw new com.neptune.auth.common.BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    private static BigDecimal dec(Object o) {
        if (o == null) return null;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }

    private static Boolean bool(Object o) {
        if (o == null) return null;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim();
        if ("1".equals(s) || "true".equalsIgnoreCase(s)) return true;
        if ("0".equals(s) || "false".equalsIgnoreCase(s)) return false;
        return null;
    }

    private static Integer intVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @GetMapping("/sub-agents")
    public Map<String, Object> list(HttpServletRequest request) {
        return subService.list(agentId(request));
    }

    @PostMapping("/sub-agents")
    public Map<String, Object> create(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Long aid = agentId(request);
        Object mb = body.get("max_batch");
        Integer maxBatch = mb == null ? null : Integer.valueOf(String.valueOf(mb).trim());
        return subService.create(aid, str(body.get("username")), str(body.get("password")),
                dec(body.get("unit_price")), maxBatch);
    }

    @GetMapping("/sub-agents/{id}/detail")
    public Map<String, Object> detail(@PathVariable Long id, HttpServletRequest request) {
        return subService.detail(agentId(request), id);
    }

    @PostMapping("/sub-agents/{id}/unlock-login")
    public Map<String, Object> unlockLogin(@PathVariable Long id, HttpServletRequest request) {
        return subService.unlockLogin(agentId(request), id);
    }

    @PostMapping("/sub-agents/{id}/toggle")
    public Map<String, Object> toggle(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        Boolean enabled = bool(body.get("enabled"));
        if (enabled == null) {
            throw new com.neptune.auth.common.BusinessException("缺少有效的 enabled 状态");
        }
        return subService.toggleEnabled(agentId(request), id, enabled);
    }

    @PostMapping("/sub-agents/{id}/reset-password")
    public Map<String, Object> resetPassword(@PathVariable Long id,
                                             @RequestBody Map<String, Object> body,
                                             HttpServletRequest request) {
        return subService.resetPassword(agentId(request), id, str(body.get("password")));
    }

    @PostMapping("/sub-agents/{id}/limits")
    public Map<String, Object> updateLimits(@PathVariable Long id,
                                            @RequestBody Map<String, Object> body,
                                            HttpServletRequest request) {
        return subService.updateMaxBatch(agentId(request), id, intVal(body.get("max_batch")));
    }

    @PostMapping("/sub-agents/{id}/transfer")
    public Map<String, Object> transfer(@PathVariable Long id,
                                        @RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        return subService.transfer(agentId(request), id, dec(body.get("amount")), str(body.get("note")));
    }

    @PostMapping("/sub-agents/{id}/price")
    public Map<String, Object> updatePrice(@PathVariable Long id,
                                           @RequestBody Map<String, Object> body,
                                           HttpServletRequest request) {
        return subService.updatePrice(agentId(request), id, dec(body.get("unit_price")));
    }
}
