package com.neptune.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 每 5 分钟记录一次在线人数快照，供平台总览的在线趋势图使用。 */
@Component
public class ClientOnlineSampler {

    private static final Logger log = LoggerFactory.getLogger(ClientOnlineSampler.class);

    private final JdbcTemplate jdbc;
    private final ClientMetaService metaService;

    public ClientOnlineSampler(JdbcTemplate jdbc, ClientMetaService metaService) {
        this.jdbc = jdbc;
        this.metaService = metaService;
    }

    @Scheduled(fixedDelay = 300_000L, initialDelay = 30_000L)
    public void sample() {
        try {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime onlineSince = now.minusSeconds(metaService.onlineWindowSeconds());
            Integer users = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM client_user WHERE deleted=0 AND last_heartbeat > ?",
                    Integer.class, onlineSince);
            Integer sessions = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM client_session WHERE COALESCE(kicked,0)=0 AND expire_at > ? AND last_seen > ?",
                    Integer.class, now, onlineSince);
            jdbc.update("INSERT INTO client_online_sample(sampled_at, online_users, online_sessions, source) VALUES (?,?,?,'sample')",
                    now, users == null ? 0 : users, sessions == null ? 0 : sessions);
        } catch (Exception e) {
            log.warn("在线人数采样失败: {}", e.getMessage());
        }
    }
}
