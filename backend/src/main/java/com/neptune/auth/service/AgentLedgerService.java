package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 代理端对账与流水。
 *
 * 范围只认登录代理：总代理看自己及整条下级线，下级队长看自己的子树，叶子只看自己。
 * 所有余额变化都按 agent_ledger 汇总；期初取期间前最后一条 balance_after，
 * 期末取期间内最后一条 balance_after，避免把当前余额误当成历史期末。
 */
@Service
public class AgentLedgerService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final AgentMapper agentMapper;
    private final AgentLedgerMapper ledgerMapper;

    public AgentLedgerService(AgentMapper agentMapper, AgentLedgerMapper ledgerMapper) {
        this.agentMapper = agentMapper;
        this.ledgerMapper = ledgerMapper;
    }

    /** 当前登录代理可查看的范围。 */
    public Map<String, Object> scope(Long agentId) {
        Agent self = requireAgent(agentId);
        LineScope s = buildScope(self, true);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Long id : s.ids) {
            Agent a = s.agents.get(id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("username", a.getUsername());
            m.put("parent_id", a.getParentId());
            m.put("depth", s.depths.getOrDefault(id, 0));
            m.put("is_self", id.equals(self.getId()));
            m.put("is_top", a.getParentId() == null);
            m.put("is_leader", s.childCounts.getOrDefault(id, 0) > 0);
            m.put("children_count", s.childCounts.getOrDefault(id, 0));
            m.put("balance", nz(a.getBalance()));
            m.put("enabled", a.getEnabled());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        out.put("self", Map.of("id", self.getId(), "username", self.getUsername()));
        out.put("has_downline", items.size() > 1);
        return out;
    }

    /** 逐笔流水，支持本人/整条线、代理、业务类型、关键词与时间范围。 */
    public Map<String, Object> ledger(Long agentId, int page, int pageSize,
                                      String bizType, String keyword, Integer days,
                                      String scope, Long filterAgentId,
                                      String period, String from, String to) {
        LineScope s = resolveScope(agentId, scope, filterAgentId, false);
        Range r = resolveRange(period, from, to, days, false);

        LambdaQueryWrapper<AgentLedger> q = new LambdaQueryWrapper<>();
        if (s.ids.size() == 1) {
            q.eq(AgentLedger::getAgentId, s.ids.get(0));
        } else {
            q.in(AgentLedger::getAgentId, s.ids);
        }
        if (bizType != null && !bizType.isBlank()) {
            q.eq(AgentLedger::getBizType, bizType.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            q.and(w -> w.like(AgentLedger::getRef, kw).or().like(AgentLedger::getRemark, kw));
        }
        if (r.start != null) {
            q.ge(AgentLedger::getCreateTime, r.start);
        }
        if (r.end != null) {
            q.lt(AgentLedger::getCreateTime, r.end);
        }
        q.orderByDesc(AgentLedger::getCreateTime).orderByDesc(AgentLedger::getId);

        Page<AgentLedger> result = ledgerMapper.selectPage(new Page<>(page, pageSize), q);
        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentLedger l : result.getRecords()) {
            Agent a = s.agents.get(l.getAgentId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("agent_id", l.getAgentId());
            m.put("agent_name", a == null ? "#" + l.getAgentId() : a.getUsername());
            m.put("agent_depth", s.depths.getOrDefault(l.getAgentId(), 0));
            m.put("agent_is_self", l.getAgentId() != null && l.getAgentId().equals(s.self.getId()));
            m.put("agent_is_top", a != null && a.getParentId() == null);
            m.put("agent_is_leader", s.childCounts.getOrDefault(l.getAgentId(), 0) > 0);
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
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("scope", s.line ? "line" : "self");
        out.put("agent_count", s.ids.size());
        out.put("period", r.period);
        out.put("from", r.fromText());
        out.put("to", r.toText());
        out.put("label", r.label);
        return out;
    }

    /** 流水汇总，兼容旧 /ledger/summary 的 charged/spent/refunded 字段。 */
    public Map<String, Object> summary(Long agentId, Integer days,
                                       String scope, Long filterAgentId,
                                       String period, String from, String to) {
        LineScope s = resolveScope(agentId, scope, filterAgentId, false);
        Range r = resolveRange(period, from, to, days, false);
        Map<Long, List<AgentLedger>> rows = loadRows(s.ids);
        LedgerSummary total = new LedgerSummary();
        for (Long id : s.ids) {
            AgentRow row = buildRow(s.agents.get(id), s, r, rows.getOrDefault(id, List.of()));
            total.add(row.sum);
        }

        Map<String, Object> out = total.toMap();
        out.put("scope", s.line ? "line" : "self");
        out.put("agent_count", s.ids.size());
        out.put("period", r.period);
        out.put("from", r.fromText());
        out.put("to", r.toText());
        out.put("label", r.label);
        return out;
    }

    /** 对账：期初/入账/出账/期末 + 按代理明细 + 近 N 个月趋势。 */
    public Map<String, Object> reconciliation(Long agentId, String scope, Long filterAgentId,
                                              String period, String from, String to,
                                              Integer days, Integer months) {
        LineScope s = resolveScope(agentId, scope, filterAgentId, true);
        Range r = resolveRange(period, from, to, days, true);
        Map<Long, List<AgentLedger>> rows = loadRows(s.ids);

        LedgerSummary total = new LedgerSummary();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Long id : s.ids) {
            AgentRow row = buildRow(s.agents.get(id), s, r, rows.getOrDefault(id, List.of()));
            total.add(row.sum);
            items.add(row.toMap());
        }
        Map<String, Object> summary = total.toMap();
        summary.put("agent_count", s.ids.size());

        int n = months == null || months <= 0 ? 6 : Math.min(months, 12);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scope", s.line ? "line" : "self");
        out.put("period", r.period);
        out.put("from", r.fromText());
        out.put("to", r.toText());
        out.put("label", r.label);
        out.put("self", Map.of("id", s.self.getId(), "username", s.self.getUsername()));
        out.put("summary", summary);
        out.put("items", items);
        out.put("trend", buildTrend(s, rows, n));
        out.put("months", n);
        return out;
    }

    // ── 范围与时间 ───────────────────────────────────────────────────

    private Agent requireAgent(Long agentId) {
        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) {
            throw new BusinessException("代理不存在", 404);
        }
        return agent;
    }

    private LineScope resolveScope(Long agentId, String scope, Long filterAgentId, boolean defaultLine) {
        Agent self = requireAgent(agentId);
        boolean line = scope == null || scope.isBlank() ? defaultLine : "line".equalsIgnoreCase(scope.trim());
        LineScope full = buildScope(self, line);
        if (filterAgentId == null) {
            return full;
        }
        if (!full.agents.containsKey(filterAgentId)) {
            throw new BusinessException("只能查看本人及名下代理的账务", 403);
        }
        LineScope restricted = new LineScope();
        restricted.self = self;
        restricted.line = line;
        restricted.agents.put(filterAgentId, full.agents.get(filterAgentId));
        restricted.ids.add(filterAgentId);
        restricted.depths.put(filterAgentId, full.depths.getOrDefault(filterAgentId, 0));
        restricted.childCounts.put(filterAgentId, full.childCounts.getOrDefault(filterAgentId, 0));
        return restricted;
    }

    private LineScope buildScope(Agent self, boolean line) {
        List<Agent> all = agentMapper.selectList(new LambdaQueryWrapper<Agent>().orderByAsc(Agent::getId));
        Map<Long, Agent> byId = new LinkedHashMap<>();
        Map<Long, List<Agent>> children = new LinkedHashMap<>();
        for (Agent a : all) {
            byId.put(a.getId(), a);
            if (a.getParentId() != null) {
                children.computeIfAbsent(a.getParentId(), k -> new ArrayList<>()).add(a);
            }
        }

        LineScope s = new LineScope();
        s.self = self;
        s.line = line;
        Deque<Long> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(self.getId());
        seen.add(self.getId());
        s.depths.put(self.getId(), 0);

        while (!queue.isEmpty()) {
            Long id = queue.poll();
            Agent a = id.equals(self.getId()) ? self : byId.get(id);
            if (a == null) {
                continue;
            }
            s.agents.put(id, a);
            s.ids.add(id);
            List<Agent> kids = children.getOrDefault(id, List.of());
            s.childCounts.put(id, kids.size());
            if (!line) {
                continue;
            }
            for (Agent kid : kids) {
                if (seen.add(kid.getId())) {
                    s.depths.put(kid.getId(), s.depths.getOrDefault(id, 0) + 1);
                    queue.add(kid.getId());
                }
            }
        }
        return s;
    }

    private Range resolveRange(String period, String from, String to, Integer days, boolean defaultMonth) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cap = now.plusSeconds(1);

        if (period != null && !period.isBlank()) {
            String p = period.trim();
            if ("all".equalsIgnoreCase(p)) {
                return new Range(null, cap, "all", null, null, "全部时间");
            }
            try {
                YearMonth ym = YearMonth.parse(p);
                LocalDateTime start = ym.atDay(1).atStartOfDay();
                LocalDateTime end = ym.plusMonths(1).atDay(1).atStartOfDay();
                LocalDateTime effectiveEnd = end.isAfter(cap) ? cap : end;
                LocalDate toDate = effectiveEnd.minusSeconds(1).toLocalDate();
                return new Range(start, effectiveEnd, ym.toString(), start.toLocalDate(), toDate, ym.toString());
            } catch (Exception e) {
                throw new BusinessException("月份格式应为 YYYY-MM");
            }
        }

        if ((from != null && !from.isBlank()) || (to != null && !to.isBlank())) {
            LocalDate f = parseDate(from, "开始日期格式应为 YYYY-MM-DD");
            LocalDate t = parseDate(to, "结束日期格式应为 YYYY-MM-DD");
            if (f != null && t != null && f.isAfter(t)) {
                throw new BusinessException("开始日期需早于结束日期");
            }
            LocalDateTime start = f == null ? null : f.atStartOfDay();
            LocalDateTime end = t == null ? cap : t.plusDays(1).atStartOfDay();
            LocalDateTime effectiveEnd = end.isAfter(cap) ? cap : end;
            LocalDate toDate = effectiveEnd.minusSeconds(1).toLocalDate();
            String label = (f == null ? "最早" : f.toString()) + " ~ " + toDate;
            return new Range(start, effectiveEnd, null, f, toDate, label);
        }

        if (days != null && days > 0) {
            LocalDateTime start = now.minusDays(days);
            return new Range(start, cap, null, start.toLocalDate(), now.toLocalDate(), "近 " + days + " 天");
        }

        if (defaultMonth) {
            YearMonth ym = YearMonth.from(now);
            LocalDateTime start = ym.atDay(1).atStartOfDay();
            return new Range(start, cap, ym.toString(), start.toLocalDate(), now.toLocalDate(), ym.toString());
        }

        return new Range(null, cap, null, null, now.toLocalDate(), "全部时间");
    }

    private LocalDate parseDate(String value, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception e) {
            throw new BusinessException(message);
        }
    }

    // ── 对账计算 ─────────────────────────────────────────────────────

    private Map<Long, List<AgentLedger>> loadRows(List<Long> ids) {
        Map<Long, List<AgentLedger>> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        List<AgentLedger> rows = ledgerMapper.selectList(new LambdaQueryWrapper<AgentLedger>()
                .in(AgentLedger::getAgentId, ids)
                .orderByAsc(AgentLedger::getCreateTime)
                .orderByAsc(AgentLedger::getId));
        for (AgentLedger l : rows) {
            out.computeIfAbsent(l.getAgentId(), k -> new ArrayList<>()).add(l);
        }
        return out;
    }

    private AgentRow buildRow(Agent a, LineScope s, Range r, List<AgentLedger> rows) {
        AgentRow row = new AgentRow();
        row.agent = a;
        row.depth = s.depths.getOrDefault(a.getId(), 0);
        row.isSelf = a.getId().equals(s.self.getId());
        row.isTop = a.getParentId() == null;
        row.children = s.childCounts.getOrDefault(a.getId(), 0);
        row.isLeader = row.children > 0;

        BigDecimal current = nz(a.getBalance());
        BigDecimal opening = current;
        BigDecimal closing = current;

        if (!rows.isEmpty()) {
            AgentLedger first = null;
            for (AgentLedger l : rows) {
                if (l.getCreateTime() != null) {
                    first = l;
                    break;
                }
            }
            if (first != null) {
                opening = nz(first.getBalanceAfter()).subtract(nz(first.getAmount()));
            }
            if (r.start != null) {
                AgentLedger beforeStart = null;
                for (AgentLedger l : rows) {
                    if (l.getCreateTime() == null) {
                        continue;
                    }
                    if (l.getCreateTime().isBefore(r.start)) {
                        beforeStart = l;
                    } else {
                        break;
                    }
                }
                if (beforeStart != null) {
                    opening = nz(beforeStart.getBalanceAfter());
                }
            }
            AgentLedger beforeEnd = null;
            for (AgentLedger l : rows) {
                if (l.getCreateTime() == null) {
                    continue;
                }
                if (r.end == null || l.getCreateTime().isBefore(r.end)) {
                    beforeEnd = l;
                } else {
                    break;
                }
            }
            closing = beforeEnd == null ? opening : nz(beforeEnd.getBalanceAfter());
        }

        row.sum.opening = opening;
        row.sum.closing = closing;
        row.sum.balance = current;
        row.sum.difference = current.subtract(closing);

        for (AgentLedger l : rows) {
            if (l.getCreateTime() == null) {
                continue;
            }
            if (r.start != null && l.getCreateTime().isBefore(r.start)) {
                continue;
            }
            if (r.end != null && !l.getCreateTime().isBefore(r.end)) {
                break;
            }
            row.sum.addRow(l);
            row.lastTime = l.getCreateTime();
        }
        row.sum.residual = closing.subtract(opening).subtract(row.sum.net);
        return row;
    }

    private List<Map<String, Object>> buildTrend(LineScope s, Map<Long, List<AgentLedger>> rows, int months) {
        YearMonth now = YearMonth.now();
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = months - 1; i >= 0; i--) {
            YearMonth ym = now.minusMonths(i);
            Range r = resolveRange(ym.toString(), null, null, null, true);
            LedgerSummary total = new LedgerSummary();
            for (Long id : s.ids) {
                AgentRow row = buildRow(s.agents.get(id), s, r, rows.getOrDefault(id, List.of()));
                total.add(row.sum);
            }
            Map<String, Object> m = total.toMap();
            m.put("month", ym.toString());
            m.put("label", ym.getMonthValue() + "月");
            m.put("agent_count", s.ids.size());
            out.add(m);
        }
        return out;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v;
    }

    private record Range(LocalDateTime start, LocalDateTime end, String period,
                         LocalDate from, LocalDate to, String label) {
        String fromText() {
            return from == null ? null : from.toString();
        }

        String toText() {
            return to == null ? null : to.toString();
        }
    }

    private static class LineScope {
        Agent self;
        boolean line;
        final Map<Long, Agent> agents = new LinkedHashMap<>();
        final List<Long> ids = new ArrayList<>();
        final Map<Long, Integer> depths = new HashMap<>();
        final Map<Long, Integer> childCounts = new HashMap<>();
    }

    private static class AgentRow {
        Agent agent;
        int depth;
        boolean isSelf;
        boolean isTop;
        boolean isLeader;
        int children;
        LocalDateTime lastTime;
        final LedgerSummary sum = new LedgerSummary();

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("agent_id", agent.getId());
            m.put("username", agent.getUsername());
            m.put("parent_id", agent.getParentId());
            m.put("depth", depth);
            m.put("is_self", isSelf);
            m.put("is_top", isTop);
            m.put("is_leader", isLeader);
            m.put("children_count", children);
            m.put("last_time", lastTime);
            m.putAll(sum.toMap());
            return m;
        }
    }

    private static class LedgerSummary {
        BigDecimal opening = ZERO;
        BigDecimal increase = ZERO;
        BigDecimal decrease = ZERO;
        BigDecimal net = ZERO;
        BigDecimal closing = ZERO;
        BigDecimal balance = ZERO;
        BigDecimal difference = ZERO;
        BigDecimal residual = ZERO;
        BigDecimal recharge = ZERO;
        BigDecimal generate = ZERO;
        BigDecimal refund = ZERO;
        BigDecimal resume = ZERO;
        BigDecimal share = ZERO;
        BigDecimal transferIn = ZERO;
        BigDecimal transferOut = ZERO;
        BigDecimal adjust = ZERO;
        int count;

        void addRow(AgentLedger l) {
            if (l.getAmount() == null) {
                return;
            }
            BigDecimal amt = l.getAmount();
            if (amt.signum() > 0) {
                increase = increase.add(amt);
            } else if (amt.signum() < 0) {
                decrease = decrease.add(amt.abs());
            }
            net = net.add(amt);
            count++;

            String type = l.getBizType() == null ? "" : l.getBizType();
            switch (type) {
                case "recharge" -> recharge = recharge.add(amt);
                case "generate" -> generate = generate.add(amt.abs());
                case "refund" -> refund = refund.add(amt);
                case "resume" -> resume = resume.add(amt.abs());
                case "subagent_share" -> share = share.add(amt);
                case "subagent_transfer_in" -> transferIn = transferIn.add(amt);
                case "subagent_transfer_out" -> transferOut = transferOut.add(amt.abs());
                case "adjust" -> adjust = adjust.add(amt);
                default -> { }
            }
        }

        void add(LedgerSummary o) {
            opening = opening.add(o.opening);
            increase = increase.add(o.increase);
            decrease = decrease.add(o.decrease);
            net = net.add(o.net);
            closing = closing.add(o.closing);
            balance = balance.add(o.balance);
            difference = difference.add(o.difference);
            residual = residual.add(o.residual);
            recharge = recharge.add(o.recharge);
            generate = generate.add(o.generate);
            refund = refund.add(o.refund);
            resume = resume.add(o.resume);
            share = share.add(o.share);
            transferIn = transferIn.add(o.transferIn);
            transferOut = transferOut.add(o.transferOut);
            adjust = adjust.add(o.adjust);
            count += o.count;
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("opening", opening);
            m.put("increase", increase);
            m.put("decrease", decrease);
            m.put("net", net);
            m.put("closing", closing);
            m.put("balance", balance);
            m.put("difference", difference);
            m.put("residual", residual);
            m.put("count", count);
            m.put("recharge", recharge);
            m.put("generate", generate);
            m.put("refund", refund);
            m.put("resume", resume);
            m.put("share", share);
            m.put("transfer_in", transferIn);
            m.put("transfer_out", transferOut);
            m.put("adjust", adjust);
            // 兼容旧流水页/旧客户端字段
            m.put("charged", recharge);
            m.put("spent", generate);
            m.put("refunded", refund);
            return m;
        }
    }
}
