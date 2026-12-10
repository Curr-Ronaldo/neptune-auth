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
 * POST /api/v1/agent/sub-agents/{id}/transfer      给下级划拨 {amount,note}（扣自己余额）
 * POST /api/v1/agent/sub-agents/{id}/price         调整下级提卡价 {unit_price}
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
