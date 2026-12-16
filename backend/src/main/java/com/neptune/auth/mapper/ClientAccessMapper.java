package com.neptune.auth.mapper;

import com.neptune.auth.domain.entity.AgentCard;
import org.apache.ibatis.annotations.*;
import java.time.LocalDateTime;
import java.util.List;

/** SQL mutations run inside the login transaction; user/card row locks serialize counters. */
@Mapper
public interface ClientAccessMapper {
    @Select("SELECT id FROM client_user WHERE id=#{id} AND deleted=0 FOR UPDATE")
    Long lockUser(Long id);

    @Insert("INSERT IGNORE INTO client_trial_grant(hwid,user_id,expire_at,created_at) VALUES(#{hwid},#{userId},#{expireAt},#{now})")
    int grantTrial(@Param("hwid") String hwid, @Param("userId") Long userId,
                   @Param("expireAt") LocalDateTime expireAt, @Param("now") LocalDateTime now);
    @Select("SELECT user_id FROM client_trial_grant WHERE hwid=#{hwid} FOR UPDATE")
    Long lockTrialOwner(String hwid);
    @Select("SELECT expire_at FROM client_trial_grant WHERE user_id=#{userId}")
    LocalDateTime trialExpireForUser(Long userId);

    @Select("SELECT COUNT(*) FROM agent_card c JOIN client_user u ON u.id=#{userId} WHERE c.deleted=0 AND (c.user_id=u.id OR (c.user_id IS NULL AND c.machine_code=u.machine_code AND c.machine_code<>'')) AND c.login_guard_locked=1")
    int relatedDisabledCount(Long userId);
    @Select("SELECT COALESCE(c.disabled_reason,'卡密已封停') FROM agent_card c JOIN client_user u ON u.id=#{userId} WHERE c.deleted=0 AND (c.user_id=u.id OR (c.user_id IS NULL AND c.machine_code=u.machine_code AND c.machine_code<>'') OR (c.disabled_by='agent-ban' AND EXISTS (SELECT 1 FROM client_manual_card_lock m WHERE m.user_id=u.id AND m.card_id=c.id))) AND c.status='disabled' AND COALESCE(c.login_guard_locked,0)=0 ORDER BY c.id LIMIT 1")
    String relatedManualDisabledReason(Long userId);
    @Select("SELECT COUNT(*) FROM client_login_guard_lock WHERE user_id=#{userId}")
    int userLockCount(Long userId);
    @Select("SELECT card_id FROM client_login_guard_lock WHERE user_id=#{userId} ORDER BY card_id")
    List<Long> lockedCards(Long userId);
    @Select("SELECT id FROM client_user WHERE deleted=0 AND machine_code=#{hwid} AND machine_code<>'' ORDER BY id FOR UPDATE")
    List<Long> lockUsersByHardware(String hwid);
    @Insert("INSERT IGNORE INTO client_manual_card_lock(user_id,card_id,created_at) VALUES(#{userId},#{cardId},#{now})")
    void linkManualLock(@Param("userId") Long userId,@Param("cardId") Long cardId,@Param("now") LocalDateTime now);
    @Delete("DELETE FROM client_manual_card_lock WHERE card_id=#{cardId}")
    void clearManualLocks(Long cardId);
    @Select("SELECT * FROM agent_card WHERE deleted=0 AND (user_id=#{userId} OR (user_id IS NULL AND machine_code=#{hwid} AND machine_code<>'')) ORDER BY id FOR UPDATE")
    List<AgentCard> lockRelatedCards(@Param("userId") Long userId, @Param("hwid") String hwid);
    @Select("SELECT * FROM agent_card WHERE id=#{cardId} AND deleted=0 FOR UPDATE")
    AgentCard lockCard(Long cardId);
    @Insert("INSERT INTO client_login_guard_event(user_id,card_id,logged_at) VALUES(#{userId},#{cardId},#{now})")
    void loginEvent(@Param("userId") Long userId, @Param("cardId") Long cardId, @Param("now") LocalDateTime now);
    @Select("SELECT COUNT(*) FROM client_login_guard_event WHERE card_id=#{cardId} AND logged_at>#{cutoff}")
    int loginCount(@Param("cardId") Long cardId, @Param("cutoff") LocalDateTime cutoff);
    @Insert("INSERT IGNORE INTO client_login_guard_lock(user_id,card_id,created_at) VALUES(#{userId},#{cardId},#{now})")
    void linkLock(@Param("userId") Long userId, @Param("cardId") Long cardId, @Param("now") LocalDateTime now);
    @Delete("DELETE FROM client_login_guard_lock WHERE card_id=#{cardId}")
    void clearLock(Long cardId);
    @Delete("DELETE FROM client_login_guard_event WHERE card_id=#{cardId}")
    void clearEvents(Long cardId);
    @Insert("INSERT INTO client_login_guard_audit(card_id,user_id,action,actor,reason,created_at) VALUES(#{cardId},#{userId},#{action},#{actor},#{reason},#{now})")
    void audit(@Param("cardId") Long cardId, @Param("userId") Long userId,
               @Param("action") String action, @Param("actor") String actor,
               @Param("reason") String reason, @Param("now") LocalDateTime now);
    @Select("SELECT DISTINCT user_id FROM client_login_guard_lock WHERE card_id=#{cardId}")
    List<Long> usersLockedByCard(Long cardId);
    @Update("UPDATE client_session SET kicked=1,kick_reason=#{reason} WHERE kicked=0 AND (user_id=#{userId} OR card_id=#{cardId})")
    int kick(@Param("userId") Long userId, @Param("cardId") Long cardId, @Param("reason") String reason);
}
