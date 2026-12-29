package com.neptune.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.neptune.auth.domain.entity.AgentCard;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 卡密
 */
@Mapper
public interface AgentCardMapper extends BaseMapper<AgentCard> {

    @Select("""
            <script>
            SELECT
              COALESCE(SUM(CASE WHEN c.status = 'unused' THEN 1 ELSE 0 END), 0) AS unused_count,
              COALESCE(SUM(CASE WHEN c.status IN ('activated', 'expired') THEN 1 ELSE 0 END), 0) AS used_count,
              COALESCE(SUM(CASE WHEN c.status = 'activated' AND c.expire_time &gt; #{now} THEN 1 ELSE 0 END), 0) AS active_count,
              COALESCE(SUM(CASE WHEN c.status = 'activated' AND c.expire_time &gt; #{now}
                                AND c.expire_time &lt;= DATE_ADD(#{now}, INTERVAL 3 DAY) THEN 1 ELSE 0 END), 0) AS expiring_count,
              COALESCE(SUM(CASE WHEN c.status IN ('disabled', 'void') THEN 1 ELSE 0 END), 0) AS disabled_count,
              COALESCE(SUM(CASE
                WHEN c.status = 'unused' THEN ROUND(COALESCE(c.unit_price, 0) * (COALESCE(c.duration_days, 0) * 24 + COALESCE(c.duration_hours, 0)), 2)
                WHEN c.status = 'activated' AND c.expire_time &gt; #{now}
                  THEN ROUND(COALESCE(c.unit_price, 0) * ROUND(TIMESTAMPDIFF(MINUTE, #{now}, c.expire_time) / 60, 2), 2)
                ELSE 0 END), 0) AS refundable_value
            FROM agent_card c
            WHERE c.deleted = 0
              <if test="agentId != null">AND c.agent_id = #{agentId}</if>
              <if test="createdFrom != null">AND c.create_time &gt;= #{createdFrom}</if>
              <if test="createdUntil != null">AND c.create_time &lt; #{createdUntil}</if>
            </script>
            """)
    Map<String, Object> cardStatusSummary(@Param("agentId") Long agentId,
                                          @Param("createdFrom") LocalDateTime createdFrom,
                                          @Param("createdUntil") LocalDateTime createdUntil,
                                          @Param("now") LocalDateTime now);

    /**
     * 按机器码聚合的终端列表（管理端 /admin/users 数据源）。
     *
     * 只统计有机器码且未逻辑删除的卡。状态判定交给 Service：
     * - alive_count > 0            → 有效
     * - disabled_count == count    → 已封停
     * - 其余                        → 已过期
     */
    @Select("""
            <script>
            SELECT
              c.machine_code                                            AS machine_code,
              COUNT(*)                                                  AS card_count,
              MAX(c.expire_time)                                        AS max_expire,
              SUM(c.unit_price * (COALESCE(c.duration_days, 0) * 24 + COALESCE(c.duration_hours, 0))) AS total_fee,
              MIN(c.activated_time)                                     AS first_activated,
              MAX(c.last_redeem_time)                                   AS last_active,
              MAX(c.activated_time)                                     AS last_activated,
              GROUP_CONCAT(DISTINCT c.agent_id)                         AS agent_ids,
              GROUP_CONCAT(DISTINCT c.batch_id)                         AS batch_ids,
              SUM(CASE WHEN c.status = 'disabled' THEN 1 ELSE 0 END)    AS disabled_count,
              SUM(CASE WHEN c.status = 'activated'
                        AND c.expire_time IS NOT NULL
                        AND c.expire_time &gt; NOW() THEN 1 ELSE 0 END)    AS alive_count,
              SUM(CASE WHEN c.expire_time IS NOT NULL
                        AND c.expire_time &lt;= NOW() THEN 1 ELSE 0 END)   AS expired_count
            FROM agent_card c
            WHERE c.machine_code &lt;&gt; '' AND c.deleted = 0
              <if test="agentId != null">AND c.agent_id = #{agentId}</if>
              <if test="keyword != null and keyword != ''">
                AND (c.machine_code LIKE CONCAT('%', #{keyword}, '%')
                     OR c.code LIKE CONCAT('%', #{keyword}, '%'))
              </if>
            GROUP BY c.machine_code
            <if test="status == 'active'">
              HAVING alive_count &gt; 0
            </if>
            <if test="status == 'expiring'">
              HAVING alive_count &gt; 0 AND max_expire &lt;= DATE_ADD(NOW(), INTERVAL 3 DAY)
            </if>
            <if test="status == 'expired'">
              HAVING alive_count = 0 AND disabled_count &lt; card_count
            </if>
            <if test="status == 'banned'">
              HAVING disabled_count = card_count
            </if>
            <if test="expireFrom != null">HAVING max_expire &gt;= #{expireFrom}</if>
            <if test="expireTo != null">HAVING max_expire &lt;= #{expireTo}</if>
            ORDER BY max_expire DESC, machine_code
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<Map<String, Object>> listTerminals(@Param("agentId") Long agentId,
                                            @Param("keyword") String keyword,
                                            @Param("status") String status,
                                            @Param("expireFrom") LocalDateTime expireFrom,
                                            @Param("expireTo") LocalDateTime expireTo,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit);

    /** 终端总数（与 listTerminals 同条件） */
    @Select("""
            <script>
            SELECT COUNT(*) FROM (
              SELECT c.machine_code
              FROM agent_card c
              WHERE c.machine_code &lt;&gt; '' AND c.deleted = 0
                <if test="agentId != null">AND c.agent_id = #{agentId}</if>
                <if test="keyword != null and keyword != ''">
                  AND (c.machine_code LIKE CONCAT('%', #{keyword}, '%')
                       OR c.code LIKE CONCAT('%', #{keyword}, '%'))
                </if>
              GROUP BY c.machine_code
              <if test="status == 'active'">
                HAVING SUM(CASE WHEN c.status = 'activated'
                                AND c.expire_time IS NOT NULL
                                AND c.expire_time &gt; NOW() THEN 1 ELSE 0 END) &gt; 0
              </if>
              <if test="status == 'expiring'">
                HAVING SUM(CASE WHEN c.status = 'activated'
                                AND c.expire_time IS NOT NULL
                                AND c.expire_time &gt; NOW() THEN 1 ELSE 0 END) &gt; 0
                   AND MAX(c.expire_time) &lt;= DATE_ADD(NOW(), INTERVAL 3 DAY)
              </if>
              <if test="status == 'expired'">
                HAVING SUM(CASE WHEN c.status = 'activated'
                                AND c.expire_time IS NOT NULL
                                AND c.expire_time &gt; NOW() THEN 1 ELSE 0 END) = 0
                   AND SUM(CASE WHEN c.status = 'disabled' THEN 1 ELSE 0 END) &lt; COUNT(*)
              </if>
              <if test="status == 'banned'">
                HAVING SUM(CASE WHEN c.status = 'disabled' THEN 1 ELSE 0 END) = COUNT(*)
              </if>
              <if test="expireFrom != null">HAVING MAX(c.expire_time) &gt;= #{expireFrom}</if>
              <if test="expireTo != null">HAVING MAX(c.expire_time) &lt;= #{expireTo}</if>
            ) t
            </script>
            """)
    long countTerminals(@Param("agentId") Long agentId,
                        @Param("keyword") String keyword,
                        @Param("status") String status,
                        @Param("expireFrom") LocalDateTime expireFrom,
                        @Param("expireTo") LocalDateTime expireTo);

    /** 某个终端绑过的所有卡（详情抽屉） */
    @Select("""
            SELECT c.*, t.name AS type_name, a.username AS agent_name
            FROM agent_card c
            LEFT JOIN agent_card_type t ON t.id = c.card_type_id
            LEFT JOIN agent a ON a.id = c.agent_id
            WHERE c.machine_code = #{machineCode} AND c.deleted = 0
            ORDER BY c.create_time DESC
            """)
    List<Map<String, Object>> listByMachine(@Param("machineCode") String machineCode);

    /** 终端验证记录（详情抽屉的轨迹） */
    @Select("""
            SELECT r.*, c.code AS card_code
            FROM agent_redeem_order r
            LEFT JOIN agent_card c ON c.id = r.card_id
            WHERE r.machine_code = #{machineCode}
            ORDER BY r.create_time DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listRedeemsByMachine(@Param("machineCode") String machineCode,
                                                    @Param("limit") int limit);
}
