package com.neptune.auth.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.domain.entity.AgentRechargeCode;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.service.AgentTierService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账户充值：充值码兑换。
 *
 * POST /api/v1/agent/recharge          兑换充值码
 * GET  /api/v1/agent/recharge/history  历史充值记录
 *
 * 充值码由管理员在后台生成分发，一码一次，兑换后立即作废。
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentRechargeController {

    private final AgentLedgerMapper ledgerMapper;
    private final AgentRechargeCodeMapper codeMapper;
    private final AgentMapper agentMapper;
    private final AgentTierService tierService;

    public AgentRechargeController(AgentLedgerMapper ledgerMapper,
                                   AgentRechargeCodeMapper codeMapper,
                                   AgentMapper agentMapper,
                                   AgentTierService tierService) {
        this.ledgerMapper = ledgerMapper;
        this.codeMapper = codeMapper;
        this.agentMapper = agentMapper;
        this.tierService = tierService;
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    /** 兑换充值码 */
    @PostMapping("/recharge")
    @Transactional
    public Map<String, Object> redeem(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        Long aid = agentId(request);

        // 充值只能总代理做：分代理的余额一律由上级划拨
        // 行锁锁住代理，避免并发充值/制卡/划拨时余额读改写丢失更新
        Agent agent = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getId, aid).last("FOR UPDATE"));
        if (agent == null) {
            throw new BusinessException("代理不存在", 404);
        }
        if (agent.getParentId() != null) {
            throw new BusinessException("分代理不能直接充值，请联系你的上级代理划拨", 403);
        }

        Object raw = body.get("code");
        String code = raw == null ? "" : String.valueOf(raw).trim();
        if (code.isEmpty()) {
            throw new BusinessException("请输入充值码");
        }
        if (code.length() > 64) {
            throw new BusinessException("充值码格式不正确");
        }

        // 充值码区分大小写，精确匹配
        AgentRechargeCode rc = codeMapper.selectOne(
                new LambdaQueryWrapper<AgentRechargeCode>().eq(AgentRechargeCode::getCode, code));

        if (rc == null) {
            throw new BusinessException("充值码无效，请检查后重试");
        }
        if ("used".equals(rc.getStatus())) {
            throw new BusinessException("该充值码已被使用");
        }
        if (!"unused".equals(rc.getStatus())) {
            throw new BusinessException("该充值码已作废");
        }
        if (rc.getExpireTime() != null && rc.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new BusinessException("该充值码已过期");
        }
        if (rc.getForAgentId() != null && !rc.getForAgentId().equals(aid)) {
            throw new BusinessException("该充值码仅限指定代理兑换");
        }

        // 标记已用（条件更新，防并发重复兑换）
        rc.setStatus("used");
        rc.setAgentId(aid);
        rc.setUsedTime(LocalDateTime.now());
        rc.setUpdateBy("agent:" + agent.getUsername());
        int affected = codeMapper.update(rc,
                new LambdaQueryWrapper<AgentRechargeCode>()
                        .eq(AgentRechargeCode::getId, rc.getId())
                        .eq(AgentRechargeCode::getStatus, "unused"));
        if (affected == 0) {
            throw new BusinessException("该充值码已被使用");
        }

        // 入账
        BigDecimal amount = rc.getAmount();
        BigDecimal balance = agent.getBalance() == null ? BigDecimal.ZERO : agent.getBalance();
        BigDecimal balanceAfter = balance.add(amount).setScale(2, RoundingMode.HALF_UP);
        agent.setBalance(balanceAfter);
        agent.setUpdateBy("agent:" + agent.getUsername());
        agentMapper.updateById(agent);

        // 流水
        AgentLedger ledger = new AgentLedger();
        ledger.setAgentId(aid);
        ledger.setAmount(amount);
        ledger.setBalanceAfter(balanceAfter);
        ledger.setBizType("recharge");
        ledger.setUnitPrice(agent.getUnitPrice());
        ledger.setRef(rc.getCode());
        ledger.setRemark("充值码兑换入账");
        ledger.setOperator("agent:" + agent.getUsername());
        ledgerMapper.insert(ledger);

        // 充值码充值同样计入累计充值并触发自动升档
        tierService.addRecharge(agent, amount);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("amount", amount);
        out.put("balance", balanceAfter);
        out.put("code", rc.getCode());
        return out;
    }

    /** 历史充值记录：agent_ledger 里 biz_type=recharge */
    @GetMapping("/recharge/history")
    public Map<String, Object> history(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "10") int pageSize,
                                       HttpServletRequest request) {
        Long aid = agentId(request);
        Page<AgentLedger> p = new Page<>(page, pageSize);
        Page<AgentLedger> result = ledgerMapper.selectPage(p,
                new LambdaQueryWrapper<AgentLedger>()
                        .eq(AgentLedger::getAgentId, aid)
                        .eq(AgentLedger::getBizType, "recharge")
                        .orderByDesc(AgentLedger::getCreateTime));

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentLedger l : result.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("amount", l.getAmount());
            m.put("balance_after", l.getBalanceAfter());
            m.put("code", l.getRef());
            m.put("remark", l.getRemark());
            m.put("created_at", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        return out;
    }
}
