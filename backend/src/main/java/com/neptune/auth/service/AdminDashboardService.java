package com.neptune.auth.service;

import com.neptune.auth.mapper.AdminDashboardMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端平台总览。金额指标按 ledger 业务类型分别统计，不把调账混入收益。
 */
@Service
public class AdminDashboardService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final AdminDashboardMapper dashboardMapper;
    private final ClientMetaService metaService;

    public AdminDashboardService(AdminDashboardMapper dashboardMapper,
                                 ClientMetaService metaService) {
        this.dashboardMapper = dashboardMapper;
        this.metaService = metaService;
    }

    public Map<String, Object> overview() {
        LocalDateTime now = LocalDateTime.now(SHANGHAI);
        LocalDate today = now.toLocalDate();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime tomorrowStart = today.plusDays(1).atStartOfDay();
        LocalDateTime yesterdayStart = today.minusDays(1).atStartOfDay();
        LocalDateTime monthStart = today.withDayOfMonth(1).atStartOfDay();
        LocalDateTime soon = now.plusDays(7);
        long onlineWindowSeconds = metaService.onlineWindowSeconds();

        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> agents = dashboardMapper.agentSummary();
        Map<String, Object> agentDates = dashboardMapper.agentCreationSummary(todayStart, tomorrowStart, monthStart);
        Map<String, Object> cards = dashboardMapper.cardSummary(now, soon, todayStart, tomorrowStart);
        Map<String, Object> ledgers = dashboardMapper.ledgerSummary(todayStart, tomorrowStart, yesterdayStart, monthStart);
        Map<String, Object> users = dashboardMapper.userSummary(now, soon, now.minusSeconds(onlineWindowSeconds),
                todayStart, tomorrowStart, yesterdayStart, monthStart);

        put(out, agents, "agents_total", "total");
        put(out, agents, "agents_active", "active");
        put(out, agents, "agents_banned", "banned");
        put(out, agentDates, "agents_today", "today");
        put(out, agentDates, "agents_month", "month");
        out.put("balance_pool", decimal(agents.get("balance_pool")));

        put(out, cards, "cards_total", "total");
        put(out, cards, "cards_unused", "unused");
        put(out, cards, "cards_activated", "activated");
        put(out, cards, "cards_expired", "expired");
        put(out, cards, "cards_disabled", "disabled");
        put(out, cards, "cards_today", "today");
        put(out, cards, "cards_activated_today", "activated_today");
        put(out, cards, "cards_expiring_7d", "expiring_7d");

        // Backward-compatible revenue keys now mean generate spend only; transfer/adjust/admin deductions are excluded.
        for (String key : List.of("revenue_total", "revenue_today", "revenue_yesterday", "revenue_month",
                "recharge_total", "recharge_today", "recharge_month", "refund_total", "refund_today", "refund_month")) {
            out.put(key, decimal(ledgers.get(key)));
        }
        out.put("net_spend_total", decimal(ledgers.get("revenue_total")).subtract(decimal(ledgers.get("refund_total"))));
        out.put("net_spend_today", decimal(ledgers.get("revenue_today")).subtract(decimal(ledgers.get("refund_today"))));
        out.put("net_spend_month", decimal(ledgers.get("revenue_month")).subtract(decimal(ledgers.get("refund_month"))));
        out.put("metric_notes", Map.of(
                "revenue", "制卡generate扣款金额，扣除作废退款前；不代表平台实收或利润",
                "recharge", "代理额度正向发放金额，不代表终端用户实收",
                "net_spend", "制卡generate扣款减作废refund返还",
                "users", "封禁优先（账号状态或启用中的用户封禁项）；有效期取账号、本人有效激活卡、本机无主有效激活卡最大值；晚于当前时间为有效，已到期为过期，无有效期为未充值",
                "online", "最后心跳严格晚于当前时间减online_window_seconds，与用户列表一致；该指标不代表许可当前有效",
                "top_agents", "本月制卡消费排序；cards为本月生成数，users为累计关联用户去重数",
                "time_zone", "Asia/Shanghai"));

        put(out, users, "users_total", "total");
        put(out, users, "users_active", "active");
        put(out, users, "users_expired", "expired");
        put(out, users, "users_banned", "banned");
        put(out, users, "users_unfunded", "unfunded");
        put(out, users, "users_online", "online");
        put(out, users, "users_logged_in_today", "logged_in_today");
        put(out, users, "users_today", "today");
        put(out, users, "users_yesterday", "yesterday");
        put(out, users, "users_month", "month");
        put(out, users, "users_expiring_7d", "expiring_7d");

        out.put("online_window_seconds", onlineWindowSeconds);
        out.put("generated_at", now);
        out.put("agents_trading_month", zero(dashboardMapper.agentsTradingMonth(monthStart, tomorrowStart)));
        out.put("top_agents", dashboardMapper.topAgents(monthStart, tomorrowStart));
        out.put("recent_registrations", dashboardMapper.recentRegistrations());
        out.put("recent_batches", dashboardMapper.recentBatches());
        out.put("trend", trend(today, tomorrowStart));

        out.put("terminals_total", zero(cards.get("terminals_total")));
        out.put("terminals_active", zero(cards.get("terminals_active")));
        out.put("today_new_terminals", zero(cards.get("today_new_terminals")));
        return out;
    }

    private List<Map<String, Object>> trend(LocalDate today, LocalDateTime tomorrowStart) {
        LocalDate startDate = today.minusDays(29);
        LocalDateTime start = startDate.atStartOfDay();
        Map<LocalDate, Map<String, Object>> ledgerDays = byDay(dashboardMapper.ledgerTrend(start, tomorrowStart));
        Map<LocalDate, Map<String, Object>> registrationDays = byDay(dashboardMapper.registrationTrend(start, tomorrowStart));
        Map<LocalDate, Map<String, Object>> activationDays = byDay(dashboardMapper.activationTrend(start, tomorrowStart));
        Map<LocalDate, Map<String, Object>> onlineDays = byDay(dashboardMapper.onlineTrend(start, tomorrowStart));
        Map<LocalDate, Map<String, Object>> loginDays = byDay(dashboardMapper.loginTrend(start, tomorrowStart));
        List<Map<String, Object>> result = new ArrayList<>(30);
        for (int i = 0; i < 30; i++) {
            LocalDate date = startDate.plusDays(i);
            Map<String, Object> ledger = ledgerDays.getOrDefault(date, Map.of());
            Map<String, Object> online = onlineDays.getOrDefault(date, Map.of());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", date.toString());
            row.put("revenue", decimal(ledger.get("revenue")));
            row.put("recharge", decimal(ledger.get("recharge")));
            row.put("registrations", zero(registrationDays.getOrDefault(date, Map.of()).get("registrations")));
            row.put("activations", zero(activationDays.getOrDefault(date, Map.of()).get("activations")));
            row.put("online_peak", zero(online.get("peak")));
            row.put("online_avg", zero(online.get("avg_online")));
            row.put("logins", zero(loginDays.getOrDefault(date, Map.of()).get("logins")));
            result.add(row);
        }
        return result;
    }

    private static Map<LocalDate, Map<String, Object>> byDay(List<Map<String, Object>> rows) {
        Map<LocalDate, Map<String, Object>> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object rawDay = row.get("day");
            LocalDate day = rawDay instanceof LocalDate d ? d
                    : rawDay instanceof java.sql.Date d ? d.toLocalDate()
                    : LocalDate.parse(rawDay.toString());
            result.put(day, row);
        }
        return result;
    }

    private static void put(Map<String, Object> target, Map<String, Object> source, String targetKey, String sourceKey) {
        target.put(targetKey, zero(source == null ? null : source.get(sourceKey)));
    }

    private static long zero(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value == null) return 0;
        return Long.parseLong(value.toString());
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal amount) return amount;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return value == null ? BigDecimal.ZERO : new BigDecimal(value.toString());
    }
}
