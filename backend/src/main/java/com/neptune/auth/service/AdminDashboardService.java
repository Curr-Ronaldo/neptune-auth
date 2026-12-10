package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端平台总览。
 */
@Service
public class AdminDashboardService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentLedgerMapper ledgerMapper;

    public AdminDashboardService(AgentMapper agentMapper,
                                 AgentCardMapper cardMapper,
                                 AgentLedgerMapper ledgerMapper) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.ledgerMapper = ledgerMapper;
    }

    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();

        // ── 代理统计 ──
        List<Agent> agents = agentMapper.selectList(new LambdaQueryWrapper<>());
        long agentsTotal = agents.size();
        long agentsActive = 0;
        long agentsBanned = 0;
        BigDecimal balancePool = BigDecimal.ZERO;
        for (Agent a : agents) {
            if (a.getEnabled() != null && a.getEnabled() == 1) {
                agentsActive++;
            } else {
                agentsBanned++;
            }
            if (a.getBalance() != null) {
                balancePool = balancePool.add(a.getBalance());
            }
        }

        // ── 卡密统计 ──
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<>());
        LocalDateTime now = LocalDateTime.now();
        long cardsTotal = cards.size();
        long cardsUnused = 0;
        long cardsActivated = 0;
        long cardsExpired = 0;
        java.util.Set<String> terminals = new java.util.HashSet<>();
        java.util.Set<String> terminalsActive = new java.util.HashSet<>();
        java.util.Set<String> todayNew = new java.util.HashSet<>();
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();

        for (AgentCard c : cards) {
            String status = c.getStatus();
            if ("unused".equals(status)) {
                cardsUnused++;
            } else if ("activated".equals(status)) {
                if (c.getExpireTime() != null && c.getExpireTime().isBefore(now)) {
                    cardsExpired++;
                } else {
                    cardsActivated++;
                }
            } else if ("expired".equals(status)) {
                cardsExpired++;
            }

            String machine = c.getMachineCode();
            if (machine != null && !machine.isBlank()) {
                terminals.add(machine);
                boolean alive = c.getExpireTime() != null
                        && c.getExpireTime().isAfter(now)
                        && !"disabled".equals(status);
                if (alive) {
                    terminalsActive.add(machine);
                }
                if (c.getActivatedTime() != null && c.getActivatedTime().isAfter(todayStart)) {
                    todayNew.add(machine);
                }
            }
        }

        // ── 收入统计 ──
        List<AgentLedger> ledgers = ledgerMapper.selectList(new LambdaQueryWrapper<AgentLedger>()
                .lt(AgentLedger::getAmount, BigDecimal.ZERO));
        BigDecimal revenueTotal = BigDecimal.ZERO;
        BigDecimal revenueToday = BigDecimal.ZERO;
        int thisYear = now.getYear();
        int thisMonth = now.getMonthValue();
        BigDecimal revenueMonth = BigDecimal.ZERO;

        for (AgentLedger l : ledgers) {
            BigDecimal amt = l.getAmount();
            if (amt == null) continue;
            BigDecimal abs = amt.abs();
            revenueTotal = revenueTotal.add(abs);
            LocalDateTime t = l.getCreateTime();
            if (t != null) {
                if (t.toLocalDate().equals(now.toLocalDate())) {
                    revenueToday = revenueToday.add(abs);
                }
                if (t.getYear() == thisYear && t.getMonthValue() == thisMonth) {
                    revenueMonth = revenueMonth.add(abs);
                }
            }
        }

        out.put("revenue_total", revenueTotal);
        out.put("revenue_today", revenueToday);
        out.put("revenue_month", revenueMonth);
        out.put("agents_total", agentsTotal);
        out.put("agents_active", agentsActive);
        out.put("agents_banned", agentsBanned);
        out.put("balance_pool", balancePool);
        out.put("cards_total", cardsTotal);
        out.put("cards_unused", cardsUnused);
        out.put("cards_activated", cardsActivated);
        out.put("cards_expired", cardsExpired);
        out.put("terminals_total", terminals.size());
        out.put("terminals_active", terminalsActive.size());
        out.put("today_new_terminals", todayNew.size());
        return out;
    }
}
