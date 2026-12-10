package com.neptune.auth.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.domain.entity.AgentLog;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import com.neptune.auth.mapper.AgentLogMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 兑换记录与操作日志。
 *
 * GET /api/v1/agent/redeem-orders   兑换记录
 * GET /api/v1/agent/logs            操作日志
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentRecordController {

    private final AgentRedeemOrderMapper redeemMapper;
    private final AgentLogMapper logMapper;

    public AgentRecordController(AgentRedeemOrderMapper redeemMapper, AgentLogMapper logMapper) {
        this.redeemMapper = redeemMapper;
        this.logMapper = logMapper;
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    @GetMapping("/redeem-orders")
    public Map<String, Object> redeemOrders(@RequestParam(defaultValue = "1") int page,
                                            @RequestParam(name = "page_size", defaultValue = "10") int pageSize,
                                            @RequestParam(required = false) String cardCode,
                                            @RequestParam(required = false) String orderNo,
                                            @RequestParam(required = false) Integer days,
                                            HttpServletRequest request) {
        Long aid = agentId(request);
        Page<AgentRedeemOrder> p = new Page<>(page, pageSize);

        LambdaQueryWrapper<AgentRedeemOrder> q = new LambdaQueryWrapper<AgentRedeemOrder>()
                .eq(AgentRedeemOrder::getAgentId, aid)
                .orderByDesc(AgentRedeemOrder::getCreateTime);
        if (cardCode != null && !cardCode.isBlank()) {
            q.like(AgentRedeemOrder::getCardCode, cardCode.trim());
        }
        if (orderNo != null && !orderNo.isBlank()) {
            q.like(AgentRedeemOrder::getOrderNo, orderNo.trim());
        }
        if (days != null && days > 0) {
            q.ge(AgentRedeemOrder::getCreateTime, LocalDateTime.now().minusDays(days));
        }

        Page<AgentRedeemOrder> result = redeemMapper.selectPage(p, q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentRedeemOrder o : result.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("order_no", o.getOrderNo());
            m.put("card_id", o.getCardId());
            m.put("card_code", o.getCardCode());
            m.put("card_type_name", o.getCardTypeName());
            m.put("machine_code", o.getMachineCode());
            m.put("client_ip", o.getClientIp());
            m.put("result", o.getResult());
            m.put("message", o.getMessage());
            m.put("created_at", o.getCreateTime());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        return out;
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "10") int pageSize,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String ip,
                                    @RequestParam(required = false) String action,
                                    @RequestParam(required = false) String category,
                                    @RequestParam(required = false) Integer days,
                                    HttpServletRequest request) {
        Object nameAttr = request.getAttribute(AuthInterceptor.ATTR_AGENT_NAME);
        String operator = nameAttr == null ? "" : "agent:" + nameAttr;

        Page<AgentLog> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<AgentLog> q = new LambdaQueryWrapper<AgentLog>()
                .eq(AgentLog::getOperator, operator)
                .orderByDesc(AgentLog::getCreateTime);

        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            q.and(w -> w.like(AgentLog::getMessage, kw)
                    .or().like(AgentLog::getTraceId, kw));
        }
        if (ip != null && !ip.isBlank()) {
            q.like(AgentLog::getSourceIp, ip.trim());
        }
        if (action != null && !action.isBlank()) {
            q.eq(AgentLog::getAction, action.trim());
        }
        if (category != null && !category.isBlank()) {
            q.eq(AgentLog::getCategory, category.trim());
        }
        if (days != null && days > 0) {
            q.ge(AgentLog::getCreateTime, LocalDateTime.now().minusDays(days));
        }

        Page<AgentLog> result = logMapper.selectPage(p, q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentLog l : result.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("trace_id", l.getTraceId());
            m.put("category", l.getCategory());
            m.put("action", l.getAction());
            m.put("level", l.getLevel());
            m.put("message", l.getMessage());
            m.put("operator", l.getOperator());
            m.put("source_ip", l.getSourceIp());
            m.put("created_at", l.getCreateTime());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        return out;
    }
}
