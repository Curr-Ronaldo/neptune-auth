package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仪表盘统计 + 流水查询。
 */
@Service
public class DashboardService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentCardTypeMapper cardTypeMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final AgentRedeemOrderMapper redeemMapper;

    public DashboardService(AgentMapper agentMapper,
                            AgentCardMapper cardMapper,
                            AgentCardTypeMapper cardTypeMapper,
                            AgentLedgerMapper ledgerMapper,
                            AgentRedeemOrderMapper redeemMapper) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.ledgerMapper = ledgerMapper;
        this.redeemMapper = redeemMapper;
    }

    /** 仪表盘：余额 + 卡密状态分布 + 7 天趋势 + 类型分布 */
    public Map<String, Object> overview(Long agentId, int trendDays) {
        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) {
            throw new BusinessException("代理商不存在", 404);
        }

        List<AgentCard> cards = cardMapper.selectList(
                new LambdaQueryWrapper<AgentCard>().eq(AgentCard::getAgentId, agentId));
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();

        long total = cards.size();
        long unused = 0;          // 未激活
        long activated = 0;       // 使用中（剩余 > 3 天）
        long expiring = 0;        // 即将到期（剩余 ≤ 3 天）
        long expired = 0;         // 已到期
        long disabled = 0;        // 已作废
        long todayCount = 0;
        Map<Long, Long> typeDist = new LinkedHashMap<>();
        LocalDateTime soon = now.plusDays(3);
        for (AgentCard c : cards) {
            String st = c.getStatus();
            if ("activated".equals(st) && c.getExpireTime() != null && c.getExpireTime().isBefore(now)) {
                st = "expired";
            }
            switch (st) {
                case "unused" -> unused++;
                case "activated" -> {
                    // 3 天内到期单独计数，避免与「使用中」重复
                    if (c.getExpireTime() != null && c.getExpireTime().isBefore(soon)) {
                        expiring++;
                    } else {
                        activated++;
                    }
                }
                case "expired" -> expired++;
                case "disabled" -> disabled++;
                default -> { }
            }
            if (c.getCreateTime() != null && c.getCreateTime().toLocalDate().equals(today)) {
                todayCount++;
            }
            typeDist.merge(c.getCardTypeId(), 1L, Long::sum);
        }

        // ── 今日流水统计 ────────────────────────────────────────────────
        List<AgentLedger> todayLedgers = ledgerMapper.selectList(
                new LambdaQueryWrapper<AgentLedger>()
                        .eq(AgentLedger::getAgentId, agentId)
                        .ge(AgentLedger::getCreateTime, today.atStartOfDay()));

        BigDecimal todayAmount = BigDecimal.ZERO;   // 今日消耗（生成扣款）
        BigDecimal todayRefund = BigDecimal.ZERO;   // 今日作废退回
        for (AgentLedger l : todayLedgers) {
            if ("generate".equals(l.getBizType())) {
                todayAmount = todayAmount.add(l.getAmount().negate());
            } else if ("refund".equals(l.getBizType())) {
                todayRefund = todayRefund.add(l.getAmount());
            }
        }

        // 累计充值
        BigDecimal totalCharged = BigDecimal.ZERO;
        for (AgentLedger l : ledgerMapper.selectList(
                new LambdaQueryWrapper<AgentLedger>()
                        .eq(AgentLedger::getAgentId, agentId)
                        .eq(AgentLedger::getBizType, "recharge"))) {
            totalCharged = totalCharged.add(l.getAmount());
        }

        // ── 领取（兑换）统计 ────────────────────────────────────────────
        List<AgentRedeemOrder> allRedeems = redeemMapper.selectList(
                new LambdaQueryWrapper<AgentRedeemOrder>()
                        .eq(AgentRedeemOrder::getAgentId, agentId)
                        .eq(AgentRedeemOrder::getResult, "ok"));
        long totalRedeems = allRedeems.size();
        long todayRedeems = 0;
        for (AgentRedeemOrder o : allRedeems) {
            if (o.getCreateTime() != null && o.getCreateTime().toLocalDate().equals(today)) {
                todayRedeems++;
            }
        }

        // ── 趋势：消耗金额 + 领取次数 ───────────────────────────────────
        List<Map<String, Object>> spendTrend = new ArrayList<>();
        List<Map<String, Object>> redeemsTrend = new ArrayList<>();
        BigDecimal weekAmount = BigDecimal.ZERO;
        for (int i = trendDays - 1; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            BigDecimal dayAmount = BigDecimal.ZERO;
            for (AgentLedger l : todayLedgers) {
                if (l.getCreateTime() != null && l.getCreateTime().toLocalDate().equals(d)
                        && "generate".equals(l.getBizType())) {
                    dayAmount = dayAmount.add(l.getAmount().negate());
                }
            }
            long dayRedeems = 0;
            for (AgentRedeemOrder o : allRedeems) {
                if (o.getCreateTime() != null && o.getCreateTime().toLocalDate().equals(d)) {
                    dayRedeems++;
                }
            }
            weekAmount = weekAmount.add(dayAmount);
            String label = String.format("%02d-%02d", d.getMonthValue(), d.getDayOfMonth());

            Map<String, Object> sp = new LinkedHashMap<>();
            sp.put("label", label);
            sp.put("amount", dayAmount);
            spendTrend.add(sp);

            Map<String, Object> rd = new LinkedHashMap<>();
            rd.put("label", label);
            rd.put("count", dayRedeems);
            redeemsTrend.add(rd);
        }

        // ── 类型分布 ────────────────────────────────────────────────────
        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AgentCardType t : cardTypeMapper.selectList(null)) {
            typeNames.put(t.getId(), t.getName());
        }
        List<Map<String, Object>> distribution = new ArrayList<>();
        typeDist.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(10)
                .forEach(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("type_id", e.getKey());
                    m.put("type_name", typeNames.getOrDefault(e.getKey(), "未知"));
                    m.put("count", e.getValue());
                    distribution.add(m);
                });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("balance", agent.getBalance());
        out.put("total_cards", total);
        out.put("unused", unused);
        out.put("sellable", unused);          // 天数模型下「可售」等同「未激活」
        out.put("activated", activated);
        out.put("expiring", expiring);        // 即将到期（剩余 ≤ 3 天）
        out.put("expired", expired);
        out.put("disabled", disabled);
        out.put("today_count", todayCount);
        out.put("today_amount", todayAmount);
        out.put("today_refund", todayRefund);
        out.put("total_charged", totalCharged);
        out.put("today_redeems", todayRedeems);
        out.put("total_redeems", totalRedeems);
        out.put("week_amount", weekAmount);
        out.put("discount", agent.getDiscount());
        out.put("unit_price", agent.getUnitPrice());
        out.put("quota_price", agent.getUnitPrice());
        out.put("agent_quota_price", agent.getUnitPrice().multiply(agent.getDiscount())
                .setScale(4, java.math.RoundingMode.HALF_UP));
        out.put("agent_unit_price", agent.getUnitPrice().multiply(agent.getDiscount())
                .setScale(4, java.math.RoundingMode.HALF_UP));
        out.put("spend_trend", spendTrend);
        out.put("redeems_trend", redeemsTrend);
        out.put("generate_trend", spendTrend.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", s.get("label"));
            m.put("count", 0);
            return m;
        }).toList());
        out.put("type_distribution", distribution);
        return out;
    }

    /** 余额流水 */
    /** 流水列表：支持业务类型 / 关键词 / 时间范围过滤 */
    public Map<String, Object> ledger(Long agentId, int page, int pageSize,
                                      String bizType, String keyword, Integer days) {
        Page<AgentLedger> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<AgentLedger> q = new LambdaQueryWrapper<AgentLedger>()
                .eq(AgentLedger::getAgentId, agentId)
                .orderByDesc(AgentLedger::getCreateTime);
        if (bizType != null && !bizType.isBlank()) {
            q.eq(AgentLedger::getBizType, bizType.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            q.and(w -> w.like(AgentLedger::getRef, kw).or().like(AgentLedger::getRemark, kw));
        }
        if (days != null && days > 0) {
            q.ge(AgentLedger::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        Page<AgentLedger> result = ledgerMapper.selectPage(p, q);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentLedger l : result.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("amount", l.getAmount());
            m.put("balance_after", l.getBalanceAfter());
            m.put("biz_type", l.getBizType());
            m.put("unit_price", l.getUnitPrice());
            m.put("ref", l.getRef());
            m.put("remark", l.getRemark());
            m.put("operator", l.getOperator());
            m.put("created_at", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        return out;
    }

    /**
     * 流水汇总。
     *
     * @param days 统计区间（1/7/30，null=全部时间）
     */
    public Map<String, Object> ledgerSummary(Long agentId, Integer days) {
        LambdaQueryWrapper<AgentLedger> q = new LambdaQueryWrapper<AgentLedger>()
                .eq(AgentLedger::getAgentId, agentId);
        if (days != null && days > 0) {
            q.ge(AgentLedger::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        List<AgentLedger> all = ledgerMapper.selectList(q);

        BigDecimal charged = BigDecimal.ZERO;   // 充值兑入
        BigDecimal spent = BigDecimal.ZERO;     // 制卡扣款（正数展示）
        BigDecimal refunded = BigDecimal.ZERO;  // 作废退回
        BigDecimal net = BigDecimal.ZERO;       // 区间净变动

        for (AgentLedger l : all) {
            if (l.getAmount() == null) continue;
            net = net.add(l.getAmount());
            switch (l.getBizType()) {
                case "recharge" -> charged = charged.add(l.getAmount());
                case "generate" -> spent = spent.add(l.getAmount().abs());
                case "refund" -> refunded = refunded.add(l.getAmount());
                default -> { }
            }
        }

        Agent agent = agentMapper.selectById(agentId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("charged", charged);
        out.put("spent", spent);
        out.put("refunded", refunded);
        out.put("net", net);
        out.put("count", all.size());
        out.put("balance", agent == null ? BigDecimal.ZERO : agent.getBalance());
        return out;
    }
}
