package com.neptune.auth.mapper;

import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Executes the actual mapper SQL against deterministic boundary rows. */
class AdminDashboardAggregateTest {

    @Test
    void aggregatesFinanceKindsAndHalfOpenNaturalDayIntervals() throws Exception {
        try (SqlSession session = session("finance")) {
            execute(session, "CREATE TABLE agent(id BIGINT, username VARCHAR, parent_id BIGINT, deleted INT)",
                    "INSERT INTO agent VALUES (100,'admin',NULL,0),(1,'agent1',100,0),(2,'agent2',100,0),(3,'root_agent',NULL,0)",
                    "CREATE TABLE agent_ledger(agent_id BIGINT, biz_type VARCHAR, amount DECIMAL(12,2), create_time TIMESTAMP)",
                    "INSERT INTO agent_ledger VALUES (1,'generate',-10.75,'2026-12-15 00:00:00')," +
                    "(1,'generate',-4,'2026-12-14 23:59:59'),(2,'generate',-7,'2026-12-16 00:00:00')," +
                    "(3,'generate',-3,'2026-12-15 02:00:00')," +
                    "(1,'transfer',-200,'2026-12-15 01:00:00'),(1,'admin_deduct',-300,'2026-12-15 01:00:00')," +
                    "(1,'adjust',-99,'2026-12-15 01:00:00'),(1,'generate',99,'2026-12-15 01:00:00')," +
                    "(1,'recharge',30,'2026-12-15 01:00:00'),(1,'admin_recharge',20,'2026-12-15 01:00:00')," +
                    "(1,'recharge',-9,'2026-12-15 01:00:00'),(1,'refund',1.25,'2026-12-15 01:00:00')");
            LocalDateTime today = LocalDateTime.of(2026, 12, 15, 0, 0);
            Map<String, Object> result = session.getMapper(AdminDashboardMapper.class)
                    .ledgerSummary(today, today.plusDays(1), today.minusDays(1), today.withDayOfMonth(1));
            amount("13.75", result.get("revenue_today"));
            amount("4", result.get("revenue_yesterday"));
            amount("17.75", result.get("revenue_month"));
            amount("24.75", result.get("revenue_total"));
            amount("50", result.get("recharge_today"));
            amount("1.25", result.get("refund_today"));
            var trend = session.getMapper(AdminDashboardMapper.class).ledgerTrend(today, today.plusDays(1));
            assertEquals(1, trend.size());
            amount("13.75", trend.getFirst().get("revenue"));
        }
    }

    @Test
    void usesAccountEffectiveExpiryAndStrictHeartbeatAndSevenDayBoundaries() throws Exception {
        try (SqlSession session = session("users")) {
            execute(session,
                    "CREATE TABLE client_user(id BIGINT, status VARCHAR, enabled INT, deleted INT, expire_time TIMESTAMP, machine_code VARCHAR, create_time TIMESTAMP, last_login_time TIMESTAMP, last_heartbeat TIMESTAMP)",
                    "CREATE TABLE client_ban(type VARCHAR,`value` VARCHAR,enabled INT,expire_at TIMESTAMP)",
                    "CREATE TABLE agent_card(user_id BIGINT, status VARCHAR, deleted INT, expire_time TIMESTAMP, machine_code VARCHAR)",
                    "INSERT INTO client_user VALUES " +
                    "(1,'active',1,0,'2026-12-22 12:00:00','one','2026-12-15 00:00:00',NULL,'2026-12-15 11:49:31')," +
                    "(2,'active',1,0,'2026-12-15 12:00:00','two','2026-12-14 23:59:59',NULL,'2026-12-15 11:49:30')," +
                    "(3,'banned',0,0,'2026-12-30 00:00:00','three','2026-12-15 00:00:00',NULL,NULL)," +
                    "(4,'active',1,0,NULL,'four','2026-12-15 00:00:00',NULL,NULL)," +
                    "(5,'active',1,0,NULL,'old','2026-12-15 00:00:00',NULL,NULL)," +
                    "(6,'active',1,1,NULL,'deleted','2026-12-15 00:00:00',NULL,NULL)",
                    "INSERT INTO agent_card VALUES (1,'expired',0,'2026-12-14 00:00:00','one')," +
                    "(NULL,'activated',0,'2026-12-22 12:00:01','old')," +
                    "(99,'activated',0,'2026-12-30 00:00:00','four')");
            LocalDateTime now = LocalDateTime.of(2026, 12, 15, 12, 0);
            Map<String, Object> result = session.getMapper(AdminDashboardMapper.class).userSummary(now, now.plusDays(7),
                    now.minusSeconds(630), now.toLocalDate().atStartOfDay(), now.toLocalDate().plusDays(1).atStartOfDay(),
                    now.toLocalDate().minusDays(1).atStartOfDay(), now.withDayOfMonth(1).toLocalDate().atStartOfDay());
            assertEquals(5, ((Number) result.get("total")).intValue());
            assertEquals(2, ((Number) result.get("active")).intValue());
            assertEquals(1, ((Number) result.get("expired")).intValue());
            assertEquals(1, ((Number) result.get("banned")).intValue());
            assertEquals(1, ((Number) result.get("unfunded")).intValue());
            assertEquals(1, ((Number) result.get("online")).intValue());
            assertEquals(1, ((Number) result.get("expiring_7d")).intValue());
            assertEquals(4, ((Number) result.get("today")).intValue());
            execute(session, "INSERT INTO client_ban VALUES('user','5',1,'2026-12-15 12:00:00')");
            session.clearCache();
            Map<String, Object> bannedAtBoundary = session.getMapper(AdminDashboardMapper.class).userSummary(now, now.plusDays(7),
                    now.minusSeconds(630), now.toLocalDate().atStartOfDay(), now.toLocalDate().plusDays(1).atStartOfDay(),
                    now.toLocalDate().minusDays(1).atStartOfDay(), now.withDayOfMonth(1).toLocalDate().atStartOfDay());
            assertEquals(2, ((Number) bannedAtBoundary.get("banned")).intValue());
            assertEquals(1, ((Number) bannedAtBoundary.get("active")).intValue());
            execute(session, "UPDATE client_ban SET expire_at='2026-12-15 11:59:59'");
            session.clearCache();
            Map<String, Object> expiredBan = session.getMapper(AdminDashboardMapper.class).userSummary(now, now.plusDays(7),
                    now.minusSeconds(630), now.toLocalDate().atStartOfDay(), now.toLocalDate().plusDays(1).atStartOfDay(),
                    now.toLocalDate().minusDays(1).atStartOfDay(), now.withDayOfMonth(1).toLocalDate().atStartOfDay());
            assertEquals(1, ((Number) expiredBan.get("banned")).intValue());
            assertEquals(2, ((Number) expiredBan.get("active")).intValue());
        }
    }

    @Test
    void agentNetworkAggregatesIncludeRootAgentsWithoutAdminAgentRow() throws Exception {
        try (SqlSession session = session("agents")) {
            execute(session,
                    "CREATE TABLE agent(id BIGINT, username VARCHAR, parent_id BIGINT, enabled INT, deleted INT, balance DECIMAL(12,2), create_time TIMESTAMP)",
                    "CREATE TABLE agent_ledger(agent_id BIGINT, biz_type VARCHAR, amount DECIMAL(12,2), create_time TIMESTAMP)",
                    "CREATE TABLE agent_card(agent_id BIGINT, user_id BIGINT, status VARCHAR, deleted INT, expire_time TIMESTAMP, machine_code VARCHAR, create_time TIMESTAMP, activated_time TIMESTAMP)",
                    "CREATE TABLE agent_generate_batch(id BIGINT,batch_id VARCHAR,agent_id BIGINT,cards INT,amount DECIMAL(12,2),deleted INT,create_time TIMESTAMP)",
                    "INSERT INTO agent VALUES(3,'root1',NULL,1,0,100,'2026-12-15 00:00:00')," +
                    "(4,'root2',NULL,0,0,50,'2026-12-14 00:00:00')," +
                    "(5,'deleted',NULL,1,1,999,'2026-12-15 00:00:00')",
                    "INSERT INTO agent_ledger VALUES(3,'generate',-30,'2026-12-15 01:00:00')," +
                    "(4,'generate',-10,'2026-12-15 02:00:00'),(3,'admin_deduct',-500,'2026-12-15 03:00:00')," +
                    "(5,'generate',-999,'2026-12-15 04:00:00')",
                    "INSERT INTO agent_card VALUES" +
                    "(3,10,'activated',0,'2026-12-30 00:00:00','m1','2026-12-15 01:00:00','2026-12-15 01:00:00')," +
                    "(3,11,'unused',0,'2026-12-30 00:00:00',NULL,'2026-12-15 01:00:00',NULL)," +
                    "(4,12,'activated',0,'2026-12-30 00:00:00','m2','2026-12-15 02:00:00','2026-12-15 02:00:00')",
                    "INSERT INTO agent_generate_batch VALUES" +
                    "(1,'B100',3,5,30,0,'2026-12-15 01:00:00'),(2,'B101',4,2,10,0,'2026-12-15 02:00:00')");
            LocalDateTime today = LocalDateTime.of(2026, 12, 15, 0, 0);
            AdminDashboardMapper mapper = session.getMapper(AdminDashboardMapper.class);

            Map<String, Object> agents = mapper.agentSummary();
            assertEquals(2, ((Number) agents.get("total")).intValue());
            assertEquals(1, ((Number) agents.get("active")).intValue());
            assertEquals(1, ((Number) agents.get("banned")).intValue());
            amount("150", agents.get("balance_pool"));
            Map<String, Object> created = mapper.agentCreationSummary(today, today.plusDays(1), today.withDayOfMonth(1));
            assertEquals(1, ((Number) created.get("today")).intValue());
            assertEquals(2, ((Number) created.get("month")).intValue());
            assertEquals(2L, mapper.agentsTradingMonth(today.withDayOfMonth(1), today.plusDays(1)));

            var top = mapper.topAgents(today.withDayOfMonth(1), today.plusDays(1));
            assertEquals(2, top.size());
            assertEquals("root1", top.get(0).get("username"));
            amount("30", top.get(0).get("revenue"));
            assertEquals(2, ((Number) top.get(0).get("cards")).intValue());
            assertEquals(2, ((Number) top.get(0).get("users")).intValue());
            assertEquals("B101", mapper.recentBatches().getFirst().get("id"));
        }
    }

    @Test
    void cardAndLeaderboardAggregatesStayDistinctAndExposeOnlyRequestedFields() throws Exception {
        try (SqlSession session = session("cards")) {
            execute(session,
                    "CREATE TABLE agent(id BIGINT, username VARCHAR, parent_id BIGINT, enabled INT, deleted INT, balance DECIMAL(12,2), create_time TIMESTAMP)",
                    "CREATE TABLE agent_ledger(agent_id BIGINT, biz_type VARCHAR, amount DECIMAL(12,2), create_time TIMESTAMP)",
                    "CREATE TABLE agent_card(agent_id BIGINT, user_id BIGINT, status VARCHAR, deleted INT, expire_time TIMESTAMP, machine_code VARCHAR, create_time TIMESTAMP, activated_time TIMESTAMP)",
                    "CREATE TABLE agent_generate_batch(id BIGINT,batch_id VARCHAR,agent_id BIGINT,cards INT,amount DECIMAL(12,2),deleted INT,create_time TIMESTAMP)",
                    "CREATE TABLE client_user(id BIGINT,username VARCHAR,deleted INT,create_time TIMESTAMP)",
                    "INSERT INTO agent VALUES(100,'admin',NULL,1,0,0,'2026-12-15 00:00:00'),(1,'agent1',100,1,0,50,'2026-12-15 00:00:00')",
                    "INSERT INTO agent_ledger VALUES(1,'generate',-10,'2026-12-15 00:00:00'),(1,'generate',-5,'2026-12-15 01:00:00'),(1,'admin_deduct',-500,'2026-12-15 02:00:00')",
                    "INSERT INTO agent_card VALUES " +
                    "(1,10,'activated',0,'2026-12-15 12:00:00','m1','2026-12-15 00:00:00','2026-12-15 00:00:00')," +
                    "(1,10,'activated',0,'2026-12-22 12:00:00','m1','2026-12-15 00:00:00','2026-12-15 00:00:00')," +
                    "(1,11,'unused',0,'2026-12-30 00:00:00','unused-machine','2026-11-30 00:00:00',NULL)," +
                    "(1,NULL,'disabled',0,'2026-12-30 00:00:00','m2','2026-12-15 00:00:00',NULL)",
                    "INSERT INTO agent_generate_batch VALUES(1,'B001',1,3,10,0,'2026-12-15 00:00:00')",
                    "INSERT INTO client_user VALUES(10,'user10',0,'2026-12-15 00:00:00')");
            LocalDateTime now = LocalDateTime.of(2026, 12, 15, 12, 0);
            LocalDateTime today = now.toLocalDate().atStartOfDay();
            AdminDashboardMapper mapper = session.getMapper(AdminDashboardMapper.class);
            Map<String, Object> cards = mapper.cardSummary(now, now.plusDays(7), today, today.plusDays(1));
            assertEquals(4, ((Number) cards.get("total")).intValue());
            assertEquals(1, ((Number) cards.get("activated")).intValue());
            assertEquals(1, ((Number) cards.get("expired")).intValue());
            assertEquals(1, ((Number) cards.get("expiring_7d")).intValue());
            assertEquals(1, ((Number) cards.get("terminals_active")).intValue());
            Map<String, Object> top = mapper.topAgents(today.withDayOfMonth(1), today.plusDays(1)).getFirst();
            amount("15", top.get("revenue"));
            assertEquals(3, ((Number) top.get("cards")).intValue());
            assertEquals(2, ((Number) top.get("users")).intValue());
            assertEquals(1L, mapper.agentsTradingMonth(today.withDayOfMonth(1), today.plusDays(1)));
            assertEquals("B001", mapper.recentBatches().getFirst().get("id"));
            assertEquals("user10", mapper.recentRegistrations().getFirst().get("username"));
            amount("50", mapper.agentSummary().get("balance_pool"));
            assertEquals(1, ((Number) mapper.agentCreationSummary(today, today.plusDays(1), today.withDayOfMonth(1)).get("today")).intValue());
        }
    }

    private static SqlSession session(String name) {
        UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:dashboard_" + name + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
        Configuration config = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
        config.addMapper(AdminDashboardMapper.class);
        return new SqlSessionFactoryBuilder().build(config).openSession();
    }

    private static void execute(SqlSession session, String... statements) throws Exception {
        try (Statement statement = session.getConnection().createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private static void amount(String expected, Object actual) {
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual));
    }
}
