package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.ClientAccessMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ClientLoginGuardService {
    public static final String SOURCE = "login-frequency";
    public static final String REASON = "滚动一小时登录次数超过限制，请联系所属代理解封";
    private final ClientAccessMapper access;
    private final AgentCardMapper cards;
    private final AgentMapper agents;
    private final AgentPermissionService permissions;
    private final ClientAccessSettings settings;
    private final ClientSecurityService security;

    public ClientLoginGuardService(ClientAccessMapper access, AgentCardMapper cards, AgentMapper agents,
                                   AgentPermissionService permissions, ClientAccessSettings settings,
                                   ClientSecurityService security) {
        this.access=access; this.cards=cards; this.agents=agents; this.permissions=permissions;
        this.settings=settings; this.security=security;
    }
    public static boolean isLocked(AgentCard c) { return Integer.valueOf(1).equals(c.getLoginGuardLocked()); }
    public void requireUnlocked(Long userId) {
        if (access.userLockCount(userId)>0 || access.relatedDisabledCount(userId)>0) throw new ApiCodeException("login_frequency_locked", REASON,403);
        String manualReason=access.relatedManualDisabledReason(userId);
        if(manualReason!=null) throw new ApiCodeException("card_disabled",manualReason,403);
    }
    /** Called only after credential, device and entitlement checks, inside the user-locked login transaction. */
    public boolean recordLogin(ClientUser user) {
        requireUnlocked(user.getId());
        if (!settings.guardEnabled()) return false;
        LocalDateTime now=LocalDateTime.now();
        List<AgentCard> relevant=access.lockRelatedCards(user.getId(), user.getMachineCode());
        List<AgentCard> active=relevant.stream().filter(c -> "activated".equals(c.getStatus())
                && c.getExpireTime()!=null && c.getExpireTime().isAfter(now)).toList();
        // Pure trial / manually granted time has no card to lock and is deliberately not counted.
        if (active.isEmpty()) return false;
        List<AgentCard> exceeded=new ArrayList<>();
        for (AgentCard c:active) {
            access.loginEvent(user.getId(),c.getId(),now);
            if (access.loginCount(c.getId(),now.minusHours(1))>settings.maxPerHour()) exceeded.add(c);
        }
        if (exceeded.isEmpty()) return false;
        for (AgentCard c:exceeded) {
            c.setLoginGuardLocked(1); c.setLoginGuardReason(REASON); c.setLoginGuardBy(SOURCE);
            c.setStatus("disabled"); c.setDisabledReason(REASON); c.setDisabledBy(SOURCE);
            cards.updateById(c);
            access.linkLock(user.getId(),c.getId(),now);
            access.audit(c.getId(),user.getId(),"lock",SOURCE,REASON,now);
            access.kick(user.getId(),c.getId(),REASON);
        }
        security.markOffline(user.getId());
        return true;
    }
    /** Owner and every ancestor form one vertical line; a visited set rejects corrupt cycles. */
    public boolean isSelfOrAncestor(Long actor, Long owner) {
        if (actor==null || owner==null) return false;
        Set<Long> seen=new HashSet<>();
        Long current=owner;
        while (current!=null && seen.add(current)) {
            if (actor.equals(current)) return true;
            Agent a=agents.selectById(current);
            current=a==null ? null:a.getParentId();
        }
        return false;
    }
    public boolean canUnlock(Long actor, AgentCard c) {
        if (!isSelfOrAncestor(actor,c.getAgentId())) return false;
        if (isLocked(c)) return true;
        return "agent-ban".equals(c.getDisabledBy()) && isSelfOrAncestor(actor,c.getDisabledByAgentId());
    }
    @Transactional
    public Map<String,Object> unlockByAgent(Long cardId,Long actor) {
        permissions.require(actor,"cards:enable","当前代理未分配启用权限");
        AgentCard c=access.lockCard(cardId);
        if (c==null) throw new BusinessException("卡密不存在",404);
        if (!isSelfOrAncestor(actor,c.getAgentId())) throw new BusinessException("仅所属代理线可解封",403);
        return unlock(c,"agent:"+actor);
    }
    @Transactional
    public Map<String,Object> unlockByAdmin(Long cardId, Long actor, String role) {
        if (!"superadmin".equals(role)) throw new BusinessException("仅超级管理员可解封",403);
        AgentCard c=access.lockCard(cardId);
        if (c==null) throw new BusinessException("卡密不存在",404);
        return unlock(c,"admin:"+actor);
    }
    private Map<String,Object> unlock(AgentCard c,String actor) {
        if (!isLocked(c)) throw new BusinessException("该卡没有登录频率锁");
        LocalDateTime now=LocalDateTime.now();
        c.setLoginGuardLocked(0); c.setLoginGuardReason(null); c.setLoginGuardBy(null);
        c.setLoginGuardResetAt(now); c.setDisabledReason(null); c.setDisabledBy(null);
        c.setStatus(c.getExpireTime()!=null && !c.getExpireTime().isAfter(now)?"expired":"activated");
        cards.update(null,new LambdaUpdateWrapper<AgentCard>()
                .eq(AgentCard::getId,c.getId()).set(AgentCard::getStatus,c.getStatus())
                .set(AgentCard::getLoginGuardLocked,0).set(AgentCard::getLoginGuardReason,null)
                .set(AgentCard::getLoginGuardBy,null).set(AgentCard::getLoginGuardResetAt,now)
                .set(AgentCard::getDisabledBy,null).set(AgentCard::getDisabledReason,null)
                .set(AgentCard::getDisabledByAgentId,null).set(AgentCard::getDisabledByAdminId,null));
        access.clearLock(c.getId()); access.clearEvents(c.getId());
        access.audit(c.getId(),null,"unlock",actor,"所属代理线免费解封并清零滚动计数",now);
        return Map.of("ok",true,"id",c.getId(),"login_guard_locked",false,"refund",0,"resume_cost",0);
    }
    @Transactional
    public Map<String,Object> banByAgent(Long cardId,Long actor,String reason) {
        permissions.require(actor,"cards:disable","当前代理未分配封卡权限");
        AgentCard candidate=cards.selectById(cardId);
        List<Long> affectedUsers=List.of();
        if(candidate!=null && candidate.getUserId()!=null) {
            access.lockUser(candidate.getUserId());
            affectedUsers=List.of(candidate.getUserId());
        } else if(candidate!=null && candidate.getMachineCode()!=null && !candidate.getMachineCode().isBlank()) {
            affectedUsers=access.lockUsersByHardware(candidate.getMachineCode());
        }
        AgentCard c=access.lockCard(cardId);
        if(c==null) throw new BusinessException("卡密不存在",404);
        if(candidate==null || !Objects.equals(candidate.getUserId(),c.getUserId())
                || !Objects.equals(candidate.getMachineCode(),c.getMachineCode()))
            throw new BusinessException("卡绑定信息已变化，请刷新后重试",409);
        if(!isSelfOrAncestor(actor,c.getAgentId())) throw new BusinessException("仅所属代理线可封卡",403);
        if(isLocked(c)||"disabled".equals(c.getStatus())) throw new BusinessException("卡密已封停，请先处理原封卡记录");
        c.setStatus("disabled"); c.setDisabledBy("agent-ban"); c.setDisabledByAgentId(actor);
        c.setDisabledReason(reason==null||reason.isBlank()?"代理手动封卡":reason.trim());
        cards.updateById(c);
        LocalDateTime now=LocalDateTime.now();
        access.audit(c.getId(),c.getUserId(),"manual-ban","agent:"+actor,c.getDisabledReason(),now);
        for(Long userId:affectedUsers) {
            access.linkManualLock(userId,c.getId(),now);
            security.kickUser(userId,c.getDisabledReason());
            access.kick(userId,c.getId(),c.getDisabledReason());
        }
        if(affectedUsers.isEmpty()) access.kick(c.getUserId(),c.getId(),c.getDisabledReason());
        return Map.of("ok",true,"id",c.getId());
    }
    @Transactional
    public Map<String,Object> unbanByAgent(Long cardId,Long actor) {
        permissions.require(actor,"cards:enable","当前代理未分配启用权限");
        AgentCard c=access.lockCard(cardId);
        if(c==null) throw new BusinessException("卡密不存在",404);
        if(isLocked(c)) throw new BusinessException("请使用登录频率解封接口");
        if(!canUnlock(actor,c)) throw new BusinessException("仅封卡者及其上级可解封",403);
        return manualUnban(c,"agent:"+actor);
    }
    @Transactional
    public Map<String,Object> unbanByAdmin(Long cardId,Long actor,String role) {
        if (!"superadmin".equals(role)) throw new BusinessException("仅超级管理员可解封",403);
        AgentCard c=access.lockCard(cardId);
        if(c==null) throw new BusinessException("卡密不存在",404);
        if(isLocked(c)) throw new BusinessException("请使用登录频率解封接口");
        if(!"agent-ban".equals(c.getDisabledBy())) throw new BusinessException("请通过原启用流程恢复");
        return manualUnban(c,"admin:"+actor);
    }
    private Map<String,Object> manualUnban(AgentCard c,String actor) {
        c.setStatus(c.getActivatedTime()==null?"unused":c.getExpireTime()!=null && c.getExpireTime().isBefore(LocalDateTime.now())?"expired":"activated");
        c.setDisabledBy(null);c.setDisabledReason(null);c.setDisabledByAgentId(null);c.setDisabledByAdminId(null);
        cards.update(null,new LambdaUpdateWrapper<AgentCard>().eq(AgentCard::getId,c.getId())
                .set(AgentCard::getStatus,c.getStatus()).set(AgentCard::getDisabledBy,null)
                .set(AgentCard::getDisabledReason,null).set(AgentCard::getDisabledByAgentId,null)
                .set(AgentCard::getDisabledByAdminId,null));
        access.clearManualLocks(c.getId());
        access.audit(c.getId(),c.getUserId(),"manual-unban",actor,"手动解封",LocalDateTime.now());
        return Map.of("ok",true,"id",c.getId());
    }
}
