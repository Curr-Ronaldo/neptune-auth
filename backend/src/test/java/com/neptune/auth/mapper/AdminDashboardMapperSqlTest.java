package com.neptune.auth.mapper;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminDashboardMapperSqlTest {

    private static Configuration configuration;

    @BeforeAll
    static void initializeMapper() {
        configuration = new Configuration();
        configuration.addMapper(AdminDashboardMapper.class);
    }

    @Test
    void ledgerAggregatesOnlyGenerateRechargeAndRefundKindsWithHalfOpenDates() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 15, 0, 0);
        String sql = configuration.getMappedStatement(AdminDashboardMapper.class.getName() + ".ledgerSummary")
                .getBoundSql(Map.of("todayStart", start, "tomorrowStart", start.plusDays(1),
                        "yesterdayStart", start.minusDays(1), "monthStart", start.withDayOfMonth(1)))
                .getSql().toLowerCase();

        assertTrue(sql.contains("biz_type = 'generate' and amount < 0"));
        assertTrue(sql.contains("biz_type in ('recharge', 'admin_recharge') and amount > 0"));
        assertTrue(sql.contains("biz_type = 'refund' and amount > 0"));
        assertFalse(sql.contains("biz_type = 'adjust'"));
        assertTrue(sql.contains("create_time >= ? and create_time < ?"));
    }

    @Test
    void cardAndUserQueriesUseStrictExpiryAndHeartbeatBoundaries() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 12, 0);
        String cardSql = configuration.getMappedStatement(AdminDashboardMapper.class.getName() + ".cardSummary")
                .getBoundSql(Map.of("now", now, "soon", now.plusDays(7),
                        "todayStart", now.toLocalDate().atStartOfDay(), "tomorrowStart", now.plusDays(1)))
                .getSql().toLowerCase();
        String userSql = configuration.getMappedStatement(AdminDashboardMapper.class.getName() + ".userSummary")
                .getBoundSql(Map.of("now", now, "soon", now.plusDays(7), "onlineSince", now.minusSeconds(90),
                        "todayStart", now.toLocalDate().atStartOfDay(), "tomorrowStart", now.plusDays(1),
                        "yesterdayStart", now.minusDays(1), "monthStart", now.withDayOfMonth(1)))
                .getSql().toLowerCase();

        assertTrue(cardSql.contains("expire_time > ? and expire_time <= ?"));
        assertTrue(cardSql.contains("expire_time <= ?"));
        assertTrue(userSql.contains("last_heartbeat > ?"));
        assertTrue(userSql.contains("expire_time > ?"));
        assertTrue(userSql.contains("effective_expire <= ?"));
    }
}
