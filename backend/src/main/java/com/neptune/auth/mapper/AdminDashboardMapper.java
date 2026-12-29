package com.neptune.auth.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** SQL-only aggregates for the administrator platform dashboard. */
@Mapper
public interface AdminDashboardMapper {

    @Select("""
            SELECT COUNT(*) AS total,
                   COALESCE(SUM(CASE WHEN enabled = 1 THEN 1 ELSE 0 END), 0) AS active,
                   COALESCE(SUM(CASE WHEN enabled IS NULL OR enabled <> 1 THEN 1 ELSE 0 END), 0) AS banned,
                   COALESCE(SUM(balance), 0) AS balance_pool
            FROM agent WHERE deleted = 0
               AND parent_id = (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1)
            """)
    Map<String, Object> agentSummary();

    @Select("""
            SELECT COALESCE(SUM(CASE WHEN create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS today,
                   COALESCE(SUM(CASE WHEN create_time >= #{monthStart} AND create_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS `month`
            FROM agent WHERE deleted = 0
               AND parent_id = (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1)
            """)
    Map<String, Object> agentCreationSummary(@Param("todayStart") LocalDateTime todayStart,
                                             @Param("tomorrowStart") LocalDateTime tomorrowStart,
                                             @Param("monthStart") LocalDateTime monthStart);

    @Select("""
            SELECT COUNT(*) AS total,
                   COALESCE(SUM(CASE WHEN status = 'unused' THEN 1 ELSE 0 END), 0) AS unused,
                   COALESCE(SUM(CASE WHEN status = 'activated' AND (expire_time IS NULL OR expire_time > #{now}) THEN 1 ELSE 0 END), 0) AS activated,
                   COALESCE(SUM(CASE WHEN status = 'expired' OR (status = 'activated' AND expire_time <= #{now}) THEN 1 ELSE 0 END), 0) AS expired,
                   COALESCE(SUM(CASE WHEN status = 'disabled' THEN 1 ELSE 0 END), 0) AS disabled,
                   COALESCE(SUM(CASE WHEN create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS today,
                   COALESCE(SUM(CASE WHEN activated_time >= #{todayStart} AND activated_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS activated_today,
                   COALESCE(SUM(CASE WHEN status = 'activated' AND expire_time > #{now} AND expire_time <= #{soon} THEN 1 ELSE 0 END), 0) AS expiring_7d,
                   COUNT(DISTINCT CASE WHEN machine_code IS NOT NULL AND machine_code <> '' THEN machine_code END) AS terminals_total,
                   COUNT(DISTINCT CASE WHEN machine_code IS NOT NULL AND machine_code <> '' AND status = 'activated' AND expire_time > #{now} THEN machine_code END) AS terminals_active,
                   COUNT(DISTINCT CASE WHEN machine_code IS NOT NULL AND machine_code <> '' AND activated_time > #{todayStart} AND activated_time < #{tomorrowStart} THEN machine_code END) AS today_new_terminals
            FROM agent_card WHERE deleted = 0
            """)
    Map<String, Object> cardSummary(@Param("now") LocalDateTime now,
                                    @Param("soon") LocalDateTime soon,
                                    @Param("todayStart") LocalDateTime todayStart,
                                    @Param("tomorrowStart") LocalDateTime tomorrowStart);

    @Select("""
            SELECT
              COALESCE(SUM(CASE WHEN biz_type = 'generate' AND amount < 0 THEN -amount ELSE 0 END), 0) AS revenue_total,
              COALESCE(SUM(CASE WHEN biz_type = 'generate' AND amount < 0 AND create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN -amount ELSE 0 END), 0) AS revenue_today,
              COALESCE(SUM(CASE WHEN biz_type = 'generate' AND amount < 0 AND create_time >= #{yesterdayStart} AND create_time < #{todayStart} THEN -amount ELSE 0 END), 0) AS revenue_yesterday,
              COALESCE(SUM(CASE WHEN biz_type = 'generate' AND amount < 0 AND create_time >= #{monthStart} AND create_time < #{tomorrowStart} THEN -amount ELSE 0 END), 0) AS revenue_month,
              COALESCE(SUM(CASE WHEN biz_type IN ('recharge', 'admin_recharge') AND amount > 0 THEN amount ELSE 0 END), 0) AS recharge_total,
              COALESCE(SUM(CASE WHEN biz_type IN ('recharge', 'admin_recharge') AND amount > 0 AND create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN amount ELSE 0 END), 0) AS recharge_today,
              COALESCE(SUM(CASE WHEN biz_type IN ('recharge', 'admin_recharge') AND amount > 0 AND create_time >= #{monthStart} AND create_time < #{tomorrowStart} THEN amount ELSE 0 END), 0) AS recharge_month,
              COALESCE(SUM(CASE WHEN biz_type = 'refund' AND amount > 0 THEN amount ELSE 0 END), 0) AS refund_total,
              COALESCE(SUM(CASE WHEN biz_type = 'refund' AND amount > 0 AND create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN amount ELSE 0 END), 0) AS refund_today,
              COALESCE(SUM(CASE WHEN biz_type = 'refund' AND amount > 0 AND create_time >= #{monthStart} AND create_time < #{tomorrowStart} THEN amount ELSE 0 END), 0) AS refund_month
            FROM (SELECT * FROM agent_ledger WHERE agent_id IN
               (SELECT id FROM agent WHERE parent_id =
                 (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1))) l
            """)
    Map<String, Object> ledgerSummary(@Param("todayStart") LocalDateTime todayStart,
                                      @Param("tomorrowStart") LocalDateTime tomorrowStart,
                                      @Param("yesterdayStart") LocalDateTime yesterdayStart,
                                      @Param("monthStart") LocalDateTime monthStart);

    @Select("""
            SELECT DATE(create_time) AS day,
                   COALESCE(SUM(CASE WHEN biz_type = 'generate' AND amount < 0 THEN -amount ELSE 0 END), 0) AS revenue,
                   COALESCE(SUM(CASE WHEN biz_type IN ('recharge', 'admin_recharge') AND amount > 0 THEN amount ELSE 0 END), 0) AS recharge
            FROM (SELECT * FROM agent_ledger WHERE agent_id IN
               (SELECT id FROM agent WHERE parent_id =
                 (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1))) l
            WHERE create_time >= #{start} AND create_time < #{end}
            GROUP BY DATE(create_time)
            """)
    List<Map<String, Object>> ledgerTrend(@Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end);

    @Select("""
            SELECT DATE(create_time) AS day, COUNT(*) AS registrations
            FROM client_user
            WHERE deleted = 0 AND create_time >= #{start} AND create_time < #{end}
            GROUP BY DATE(create_time)
            """)
    List<Map<String, Object>> registrationTrend(@Param("start") LocalDateTime start,
                                                @Param("end") LocalDateTime end);

    @Select("""
            SELECT DATE(activated_time) AS day, COUNT(*) AS activations
            FROM agent_card
            WHERE deleted = 0 AND activated_time >= #{start} AND activated_time < #{end}
            GROUP BY DATE(activated_time)
            """)
    List<Map<String, Object>> activationTrend(@Param("start") LocalDateTime start,
                                              @Param("end") LocalDateTime end);

    @Select("""
            SELECT DATE(sampled_at) AS day,
                   MAX(online_users) AS peak,
                   ROUND(AVG(online_users)) AS avg_online
            FROM client_online_sample
            WHERE sampled_at >= #{start} AND sampled_at < #{end}
            GROUP BY DATE(sampled_at)
            """)
    List<Map<String, Object>> onlineTrend(@Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end);

    @Select("""
            SELECT DATE(create_time) AS day, COUNT(*) AS logins
            FROM client_login_log
            WHERE result = 'ok' AND create_time >= #{start} AND create_time < #{end}
            GROUP BY DATE(create_time)
            """)
    List<Map<String, Object>> loginTrend(@Param("start") LocalDateTime start,
                                         @Param("end") LocalDateTime end);

    @Select("""
            SELECT COUNT(DISTINCT agent_id)
            FROM (SELECT * FROM agent_ledger WHERE agent_id IN
               (SELECT id FROM agent WHERE parent_id =
                 (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1))) l
            WHERE biz_type = 'generate' AND amount < 0
              AND create_time >= #{monthStart} AND create_time < #{end}
            """)
    Long agentsTradingMonth(@Param("monthStart") LocalDateTime monthStart,
                            @Param("end") LocalDateTime end);

    @Select("""
            SELECT a.id, a.username, SUM(-l.amount) AS revenue,
                   (SELECT COUNT(*) FROM agent_card c WHERE c.agent_id = a.id AND c.deleted = 0
                      AND c.create_time >= #{monthStart} AND c.create_time < #{end}) AS cards,
                   (SELECT COUNT(DISTINCT c.user_id) FROM agent_card c WHERE c.agent_id = a.id AND c.deleted = 0
                      AND c.user_id IS NOT NULL) AS users
            FROM (SELECT * FROM agent_ledger WHERE agent_id IN
               (SELECT id FROM agent WHERE parent_id =
                 (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1))) l JOIN agent a ON a.id = l.agent_id
            WHERE a.deleted = 0 AND a.parent_id = (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1)
               AND l.biz_type = 'generate' AND l.amount < 0
              AND l.create_time >= #{monthStart} AND l.create_time < #{end}
            GROUP BY a.id, a.username
            ORDER BY revenue DESC, a.id
            LIMIT 5
            """)
    List<Map<String, Object>> topAgents(@Param("monthStart") LocalDateTime monthStart,
                                        @Param("end") LocalDateTime end);

    @Select("""
            SELECT COUNT(*) AS total,
                   COALESCE(SUM(CASE WHEN is_banned = 0 AND effective_expire > #{now} THEN 1 ELSE 0 END), 0) AS active,
                   COALESCE(SUM(is_banned), 0) AS banned,
                   COALESCE(SUM(CASE WHEN is_banned = 0 AND effective_expire <= #{now} THEN 1 ELSE 0 END), 0) AS expired,
                   COALESCE(SUM(CASE WHEN is_banned = 0 AND effective_expire IS NULL THEN 1 ELSE 0 END), 0) AS unfunded,
                   COALESCE(SUM(CASE WHEN last_heartbeat > #{onlineSince} THEN 1 ELSE 0 END), 0) AS online,
                   COALESCE(SUM(CASE WHEN last_login_time >= #{todayStart} AND last_login_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS logged_in_today,
                   COALESCE(SUM(CASE WHEN create_time >= #{todayStart} AND create_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS today,
                   COALESCE(SUM(CASE WHEN create_time >= #{yesterdayStart} AND create_time < #{todayStart} THEN 1 ELSE 0 END), 0) AS yesterday,
                   COALESCE(SUM(CASE WHEN create_time >= #{monthStart} AND create_time < #{tomorrowStart} THEN 1 ELSE 0 END), 0) AS `month`,
                   COALESCE(SUM(CASE WHEN is_banned = 0 AND effective_expire > #{now} AND effective_expire <= #{soon} THEN 1 ELSE 0 END), 0) AS expiring_7d
            FROM (
              SELECT u.create_time, u.last_login_time, u.last_heartbeat,
                     CASE WHEN u.status = 'banned' OR u.enabled IS NULL OR u.enabled <> 1
                            OR EXISTS (SELECT 1 FROM client_ban b WHERE b.type = 'user'
                              AND b.`value` = CONCAT('', u.id) AND b.enabled = 1
                              AND (b.expire_at IS NULL OR b.expire_at >= #{now}))
                          THEN 1 ELSE 0 END AS is_banned,
                     CASE WHEN u.expire_time IS NULL THEN c.max_expire
                          WHEN c.max_expire IS NULL THEN u.expire_time
                          WHEN u.expire_time > c.max_expire THEN u.expire_time ELSE c.max_expire END AS effective_expire
              FROM client_user u
              LEFT JOIN (
                SELECT u.id AS user_id, MAX(c.expire_time) AS max_expire
                FROM client_user u JOIN agent_card c ON
                  (c.user_id = u.id OR (c.user_id IS NULL AND u.machine_code IS NOT NULL
                    AND TRIM(u.machine_code) <> '' AND c.machine_code = u.machine_code))
                WHERE u.deleted = 0 AND c.deleted = 0 AND c.status = 'activated'
                  AND c.expire_time > #{now}
                GROUP BY u.id
              ) c ON c.user_id = u.id
              WHERE u.deleted = 0
            ) account_state
            """)
    Map<String, Object> userSummary(@Param("now") LocalDateTime now,
                                    @Param("soon") LocalDateTime soon,
                                    @Param("onlineSince") LocalDateTime onlineSince,
                                    @Param("todayStart") LocalDateTime todayStart,
                                    @Param("tomorrowStart") LocalDateTime tomorrowStart,
                                    @Param("yesterdayStart") LocalDateTime yesterdayStart,
                                    @Param("monthStart") LocalDateTime monthStart);

    @Select("""
            SELECT id, username, create_time
            FROM client_user WHERE deleted = 0
            ORDER BY create_time DESC, id DESC LIMIT 5
            """)
    List<Map<String, Object>> recentRegistrations();

    @Select("""
            SELECT b.batch_id AS id, a.username AS agent_name,
                   b.cards AS count, b.amount AS total_cost, b.create_time
            FROM agent_generate_batch b
            LEFT JOIN agent a ON a.id = b.agent_id
            WHERE b.deleted = 0
               AND b.agent_id IN (SELECT id FROM agent WHERE parent_id =
                 (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1))
            ORDER BY b.create_time DESC, b.id DESC LIMIT 5
            """)
    List<Map<String, Object>> recentBatches();
}
