package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.*;
import com.neptune.auth.mapper.*;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClientAccessPolicyTest {
    ClientAccessMapper access;
    AgentCardMapper cards;
    AgentMapper agents;
    AgentPermissionService permissions;
    ClientAccessSettings settings;
    ClientSecurityService security;
    ClientLoginGuardService guard;
    ClientUser user;
    AgentCard card;
    @BeforeEach void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(),"access-tests"),AgentCard.class);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(),"access-tests"),ClientUser.class);
        access=mock(ClientAccessMapper.class); cards=mock(AgentCardMapper.class); agents=mock(AgentMapper.class);
        permissions=mock(AgentPermissionService.class); settings=mock(ClientAccessSettings.class);
        security=mock(ClientSecurityService.class);
        guard=new ClientLoginGuardService(access,cards,agents,permissions,settings,security);
        user=new ClientUser(); user.setId(7L);user.setUsername("tester");user.setEnabled(1);user.setStatus("active");user.setMachineCode("DEVICE");
        user.setPassword(new BCryptPasswordEncoder().encode("password"));
        card=new AgentCard();card.setId(11L);card.setUserId(7L);card.setAgentId(2L);card.setStatus("activated");
        card.setActivatedTime(LocalDateTime.now().minusDays(1));card.setExpireTime(LocalDateTime.now().plusDays(3));
        when(settings.guardEnabled()).thenReturn(true);when(settings.maxPerHour()).thenReturn(2);
        when(access.lockRelatedCards(7L,"DEVICE")).thenReturn(List.of(card));
    }
    @Test void permitsThresholdAndLocksNextAttempt() {
        when(access.loginCount(eq(11L),any())).thenReturn(2,3);
        assertFalse(guard.recordLogin(user));
        verify(access,never()).linkLock(any(),any(),any());
        assertTrue(guard.recordLogin(user));
        assertEquals("disabled",card.getStatus());assertEquals("login-frequency",card.getDisabledBy());
        assertTrue(ClientLoginGuardService.isLocked(card));
        verify(access).linkLock(eq(7L),eq(11L),any());verify(access).kick(7L,11L,ClientLoginGuardService.REASON);
        verify(security).markOffline(7L);
    }
    @Test void noCardTrialDoesNotAccumulateCardEvents() {
        when(access.lockRelatedCards(7L,"DEVICE")).thenReturn(List.of());
        assertFalse(guard.recordLogin(user)); verify(access,never()).loginEvent(any(),any(),any());
    }
    @Test void manualLockReturnsItsOwnCodeAndReason() {
        when(access.relatedManualDisabledReason(7L)).thenReturn("上级手动封卡");
        com.neptune.auth.common.ApiCodeException e=assertThrows(com.neptune.auth.common.ApiCodeException.class,()->guard.requireUnlocked(7L));
        assertEquals("card_disabled",e.getCode());assertEquals("上级手动封卡",e.getMessage());
    }
    @Test void disabledSettingStillEnforcesPersistedLocks() {
        when(settings.guardEnabled()).thenReturn(false);when(access.userLockCount(7L)).thenReturn(1);
        assertThrows(BusinessException.class,()->guard.recordLogin(user));
    }
    @Test void manualOrFrequencyCardBlocksPaidAccountFallback() {
        when(access.relatedDisabledCount(7L)).thenReturn(1);
        assertThrows(BusinessException.class,()->guard.requireUnlocked(7L));
    }
    @Test void siblingAndDescendantCannotUnlock() {
        Agent owner=new Agent();owner.setId(2L);owner.setParentId(1L);
        Agent parent=new Agent();parent.setId(1L);
        when(agents.selectById(2L)).thenReturn(owner);when(agents.selectById(1L)).thenReturn(parent);
        when(access.lockCard(11L)).thenReturn(card);card.setLoginGuardLocked(1);
        assertThrows(BusinessException.class,()->guard.unlockByAgent(11L,3L));
        assertThrows(BusinessException.class,()->guard.unlockByAgent(11L,4L));
        assertTrue(guard.isSelfOrAncestor(1L,2L));assertTrue(guard.isSelfOrAncestor(2L,2L));
        verify(access,never()).clearEvents(any());
    }
    @Test void parentUnlockIsFreeClearsEventsAndRequiresPermission() {
        Agent owner=new Agent();owner.setId(2L);owner.setParentId(1L);when(agents.selectById(2L)).thenReturn(owner);
        when(access.lockCard(11L)).thenReturn(card);card.setLoginGuardLocked(1);
        Map<String,Object> out=guard.unlockByAgent(11L,1L);
        assertEquals(0,out.get("resume_cost"));assertEquals(false,out.get("login_guard_locked"));
        verify(permissions).require(eq(1L),eq("cards:enable"),any());
        verify(access).clearEvents(11L);verify(access).clearLock(11L);verify(cards).update(isNull(),any());
    }
    @Test void onlySuperadminCanUseAdminUnlock() {
        assertThrows(BusinessException.class,()->guard.unlockByAdmin(11L,1L,"operator"));
        when(access.lockCard(11L)).thenReturn(card);card.setLoginGuardLocked(1);
        assertTrue((Boolean)guard.unlockByAdmin(11L,1L,"superadmin").get("ok"));
    }
    @Test void manualBanRequiresBanningActorOrAncestor() {
        Agent owner=new Agent();owner.setId(2L);owner.setParentId(1L);when(agents.selectById(2L)).thenReturn(owner);
        card.setDisabledBy("agent-ban");card.setDisabledByAgentId(1L);
        assertFalse(guard.canUnlock(2L,card));assertTrue(guard.canUnlock(1L,card));
    }
    private ClientAuthService auth(ClientUserMapper users) {
        return new ClientAuthService(users,cards,security,mock(ClientCardLogService.class),mock(ClientRechargeService.class),
            mock(ClientMetaService.class),mock(ClientRateLimiter.class),mock(ClientDeviceService.class),access,settings,guard,
            mock(ClientEnvGuardService.class),
            mock(ApiSignService.class), mock(ProfileLeaseService.class),
            mock(SystemSettingMapper.class),mock(AgentCardTypeMapper.class),300,false,60);
    }
    @Test void trialRetryReturnsFixedExpiryWithoutExtendingPaidTimeOrCreatingSession() {
        when(settings.trialEnabled()).thenReturn(true);
        ClientUserMapper users=mock(ClientUserMapper.class);when(users.selectOne(any())).thenReturn(user);when(users.selectById(7L)).thenReturn(user);
        LocalDateTime fixed=LocalDateTime.now().plusMinutes(30),paid=LocalDateTime.now().plusDays(10);user.setExpireTime(paid);
        when(access.trialExpireForUser(7L)).thenReturn(fixed);when(access.lockTrialOwner("DEVICE")).thenReturn(7L);
        ClientAuthService auth=auth(users);
        assertEquals(fixed,auth.trial("tester","password"," device ","127.0.0.1",Map.of()).get("trial_expire_at"));
        assertEquals(fixed,auth.trial("tester","password","DEVICE","127.0.0.1",Map.of()).get("trial_expire_at"));
        assertEquals(paid,user.getExpireTime());verify(access,never()).grantTrial(any(),any(),any(),any());
        verify(security,never()).createSession(any(),any(),any(),any(),any(),any(),anyLong());
    }
    @Test void trialRejectsCredentialFailureBeforeGrant() {
        when(settings.trialEnabled()).thenReturn(true);ClientUserMapper users=mock(ClientUserMapper.class);when(users.selectOne(any())).thenReturn(user);
        assertThrows(BusinessException.class,()->auth(users).trial("tester","wrong","DEVICE","127.0.0.1",Map.of()));
        verify(access,never()).grantTrial(any(),any(),any(),any());
    }
    @Test void deviceTrialCannotBeTransferredToOtherAccount() {
        when(settings.trialEnabled()).thenReturn(true);when(settings.trialMinutes()).thenReturn(30);
        ClientUserMapper users=mock(ClientUserMapper.class);when(users.selectOne(any())).thenReturn(user);when(users.selectById(7L)).thenReturn(user);
        when(access.lockTrialOwner("DEVICE")).thenReturn(8L);
        assertThrows(BusinessException.class,()->auth(users).trial("tester","password","DEVICE","127.0.0.1",Map.of()));
    }
    @Test void settingRangesAreValidated() {
        assertThrows(BusinessException.class,()->ClientAccessSettings.validate("auth_trial_minutes",0));
        assertThrows(BusinessException.class,()->ClientAccessSettings.validate("auth_login_guard_max_per_hour",10001));
        assertThrows(BusinessException.class,()->ClientAccessSettings.validate("auth_trial_enabled","perhaps"));
        assertDoesNotThrow(()->ClientAccessSettings.validate("auth_trial_minutes",30));
    }
}
