package com.neptune.auth.service;

import com.neptune.auth.mapper.AgentLoginGuardMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class AgentLoginGuardService {
    public static final int MAX_FAILURES = 5;
    private static final int WINDOW_HOURS = 1;

    private final AgentLoginGuardMapper mapper;
    private final JdbcTemplate jdbc;

    public AgentLoginGuardService(AgentLoginGuardMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.jdbc = jdbc;
    }

    public boolean isFrozen(Long agentId) {
        return mapper.frozenCount(agentId) > 0;
    }

    /** Stores the failure atomically; the fifth recent failure creates a permanent freeze. */
    @Transactional
    public boolean recordFailure(Long agentId) {
        if (mapper.lockAgentRow(agentId) == null) return false;
        List<LocalDateTime> history = jdbc.query(
                "SELECT failure_1_at,failure_2_at,failure_3_at,failure_4_at,failure_5_at,frozen_at " +
                        "FROM agent_login_failure_guard WHERE agent_id=?",
                (rs, row) -> {
                    List<LocalDateTime> values = new ArrayList<>(6);
                    values.add(local(rs.getTimestamp("failure_1_at")));
                    values.add(local(rs.getTimestamp("failure_2_at")));
                    values.add(local(rs.getTimestamp("failure_3_at")));
                    values.add(local(rs.getTimestamp("failure_4_at")));
                    values.add(local(rs.getTimestamp("failure_5_at")));
                    values.add(local(rs.getTimestamp("frozen_at")));
                    return values;
                },
                agentId).stream().findFirst().orElse(null);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minusHours(WINDOW_HOURS);
        if (history == null) {
            jdbc.update("INSERT INTO agent_login_failure_guard " +
                            "(agent_id,failure_1_at,failure_2_at,failure_3_at,failure_4_at,failure_5_at,frozen_at,updated_at) " +
                            "VALUES(?,?,NULL,NULL,NULL,NULL,NULL,?)",
                    agentId, Timestamp.valueOf(now), Timestamp.valueOf(now));
            return false;
        }
        if (history.get(5) != null) return true;
        long recent = history.subList(0, 4).stream().filter(t -> t != null && !t.isBefore(cutoff)).count();
        LocalDateTime frozenAt = recent >= MAX_FAILURES - 1 ? now : null;
        jdbc.update("UPDATE agent_login_failure_guard SET failure_5_at=?,failure_4_at=?,failure_3_at=?," +
                        "failure_2_at=?,failure_1_at=?,frozen_at=?,updated_at=? WHERE agent_id=?",
                history.get(3) == null ? null : Timestamp.valueOf(history.get(3)),
                history.get(2) == null ? null : Timestamp.valueOf(history.get(2)),
                history.get(1) == null ? null : Timestamp.valueOf(history.get(1)),
                history.get(0) == null ? null : Timestamp.valueOf(history.get(0)),
                Timestamp.valueOf(now), frozenAt == null ? null : Timestamp.valueOf(frozenAt),
                Timestamp.valueOf(now), agentId);
        return frozenAt != null;
    }

    /** Explicitly clears the rolling failure history and permanent freeze after ancestor authorization. */
    @Transactional
    public void unfreeze(Long agentId) {
        mapper.lockAgentRow(agentId);
        mapper.clearFailures(agentId);
    }

    private static LocalDateTime local(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }
}
