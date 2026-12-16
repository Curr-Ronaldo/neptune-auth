package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.neptune.auth.mapper.AgentLoginGuardMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AgentLoginGuardServiceTest {
    private SqlSession session;
    private AgentLoginGuardService guard;
    private JdbcTemplate jdbc;

    @BeforeEach void setUp() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:agent_login_guard_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("agent-login-guard", new JdbcTransactionFactory(), ds));
        config.addMapper(AgentLoginGuardMapper.class);
        session = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(config).openSession(true);
        jdbc = new JdbcTemplate(ds);
        try (Connection connection = ds.getConnection(); Statement sql = connection.createStatement()) {
            sql.execute("CREATE TABLE agent (id BIGINT PRIMARY KEY)");
            sql.execute("CREATE TABLE agent_login_failure_guard (agent_id BIGINT PRIMARY KEY," +
                    "failure_1_at TIMESTAMP(6),failure_2_at TIMESTAMP(6),failure_3_at TIMESTAMP(6)," +
                    "failure_4_at TIMESTAMP(6),failure_5_at TIMESTAMP(6),frozen_at TIMESTAMP(6),updated_at TIMESTAMP(6) NOT NULL)");
        }
        jdbc.update("INSERT INTO agent(id) VALUES(1),(2)");
        guard = new AgentLoginGuardService(session.getMapper(AgentLoginGuardMapper.class), jdbc);
    }

    @AfterEach void close() { if (session != null) session.close(); }

    @Test void fifthRecentFailureFreezesPermanentlyUntilExplicitAncestorUnlock() {
        LocalDateTime now = LocalDateTime.now();
        seed(1L, now.minusMinutes(1), now.minusMinutes(15), now.minusMinutes(30),
                now.minusMinutes(45), now.minusHours(2), null);

        assertTrue(guard.recordFailure(1L));
        assertTrue(guard.isFrozen(1L));
        assertTrue(guard.recordFailure(1L));
        assertTrue(guard.isFrozen(1L), "aging failure timestamps never automatically unfreezes the account");

        guard.unfreeze(1L);
        assertFalse(guard.isFrozen(1L));
    }

    @Test void staleFailureDoesNotCountTowardRollingHourThreshold() {
        LocalDateTime now = LocalDateTime.now();
        seed(2L, now.minusMinutes(15), now.minusMinutes(30), now.minusMinutes(45),
                now.minusHours(2), null, null);

        assertFalse(guard.recordFailure(2L));
        assertFalse(guard.isFrozen(2L));
    }

    private void seed(long id, LocalDateTime f1, LocalDateTime f2, LocalDateTime f3,
                      LocalDateTime f4, LocalDateTime f5, LocalDateTime frozenAt) {
        jdbc.update("INSERT INTO agent_login_failure_guard " +
                        "(agent_id,failure_1_at,failure_2_at,failure_3_at,failure_4_at,failure_5_at,frozen_at,updated_at) " +
                        "VALUES(?,?,?,?,?,?,?,?)",
                id, timestamp(f1), timestamp(f2), timestamp(f3), timestamp(f4), timestamp(f5),
                timestamp(frozenAt), Timestamp.valueOf(LocalDateTime.now()));
    }

    private static Timestamp timestamp(LocalDateTime value) {
        return value == null ? null : Timestamp.valueOf(value);
    }
}
