package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentAuthServiceTest {
    private AgentMapper agents;
    private TokenService tokens;
    private LogService logs;
    private AgentLoginGuardService guard;
    private AgentLoginLockService lock;
    private SecuritySettings security;
    private TwoFactorService twoFactor;
    private AgentAuthService service;
    private Agent agent;

    @BeforeEach void setUp() {
        agents = mock(AgentMapper.class);
        tokens = mock(TokenService.class);
        logs = mock(LogService.class);
        guard = mock(AgentLoginGuardService.class);
        lock = mock(AgentLoginLockService.class);
        security = mock(SecuritySettings.class);
        twoFactor = mock(TwoFactorService.class);
        service = new AgentAuthService(agents, tokens, logs, mock(AgentPermissionService.class), guard,
                lock, security, twoFactor);
        agent = new Agent();
        agent.setId(42L);
        agent.setUsername("agent-test");
        agent.setPassword(new BCryptPasswordEncoder().encode("correct-password"));
        agent.setEnabled(1);
        when(agents.selectOne(any(LambdaQueryWrapper.class))).thenReturn(agent);
        when(tokens.issue(42L, "agent-test")).thenReturn("test-token");
        when(tokens.getExpireSeconds()).thenReturn(3600L);
        when(guard.isFrozen(42L)).thenReturn(false);
        when(lock.lockedSeconds(eq("agent"), anyLong())).thenReturn(0L);
        when(lock.recordFailure(anyString(), anyLong(), anyInt(), anyInt(), anyInt())).thenReturn(false);
        when(security.agentMaxFail()).thenReturn(5);
        when(security.agentWindowSeconds()).thenReturn(600);
        when(security.agentLockMinutes()).thenReturn(60);
        when(security.agent2faRequired()).thenReturn(false);
        when(twoFactor.isEnabled(eq("agent"), anyLong())).thenReturn(false);
    }

    @Test void fifthBadPasswordFreezesAccountAndEvenCorrectPasswordIsRejectedDuringFreeze() {
        when(guard.recordFailure(42L)).thenReturn(false, false, false, false, true);
        for (int i = 0; i < 4; i++) {
            BusinessException failure = assertThrows(BusinessException.class,
                    () -> service.login("agent-test", "wrong-password", "127.0.0.1"));
            assertEquals(401, failure.getStatus());
        }
        BusinessException fifth = assertThrows(BusinessException.class,
                () -> service.login("agent-test", "wrong-password", "127.0.0.1"));
        assertEquals(423, fifth.getStatus());

        when(guard.isFrozen(42L)).thenReturn(true);
        BusinessException frozen = assertThrows(BusinessException.class,
                () -> service.login("agent-test", "correct-password", "127.0.0.1"));
        assertEquals(423, frozen.getStatus());
        verify(tokens, never()).issue(anyLong(), anyString());
    }

    @Test void successfulLoginDoesNotAddFailureAndIssuesToken() {
        var result = service.login("agent-test", "correct-password", "127.0.0.1");
        assertEquals(true, result.get("ok"));
        assertEquals("test-token", result.get("token"));
        verify(guard, never()).recordFailure(42L);
        verify(guard, never()).unfreeze(42L);
        verify(tokens).issue(42L, "agent-test");
        verify(lock).recordSuccess("agent", 42L);
    }

    @Test void unknownUsernameDoesNotCreateAgentFailureState() {
        when(agents.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.login("missing", "wrong-password", "127.0.0.1"));
        assertEquals(401, failure.getStatus());
        verifyNoInteractions(guard);
    }

    @Test void accountLockReturns423BeforePasswordCheck() {
        when(lock.lockedSeconds("agent", 42L)).thenReturn(120L);
        when(lock.lockedException(120L)).thenReturn(new BusinessException("已锁定", 423));
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.login("agent-test", "correct-password", "127.0.0.1"));
        assertEquals(423, e.getStatus());
        verify(tokens, never()).issue(anyLong(), anyString());
    }

    @Test void fifthFailureLocksAccount() {
        when(lock.recordFailure(eq("agent"), eq(42L), anyInt(), anyInt(), anyInt())).thenReturn(true);
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.login("agent-test", "wrong-password", "127.0.0.1"));
        assertEquals(423, e.getStatus());
    }

    @Test void successfulLoginWith2faReturnsChallenge() {
        when(twoFactor.isEnabled("agent", 42L)).thenReturn(true);
        when(twoFactor.startChallenge("agent", 42L, "agent-test")).thenReturn("cid-1");
        var result = service.login("agent-test", "correct-password", "127.0.0.1");
        assertEquals(true, result.get("need_2fa"));
        assertEquals("cid-1", result.get("challenge_id"));
        verify(tokens, never()).issue(anyLong(), anyString());
    }

    @Test void login2faReturnsToken() {
        TwoFactorService.Challenge c = new TwoFactorService.Challenge("agent", 42L, "agent-test", Long.MAX_VALUE);
        when(twoFactor.verifyChallenge("cid-1", "123456", null)).thenReturn(c);
        when(agents.selectById(42L)).thenReturn(agent);
        var result = service.login2fa("cid-1", "123456", null, "127.0.0.1");
        assertEquals("test-token", result.get("token"));
        assertEquals(false, result.get("need_2fa"));
        verify(tokens).issue(42L, "agent-test");
    }

    @Test void login2faWrongCodeThrows401() {
        when(twoFactor.verifyChallenge("cid-1", "000000", null)).thenReturn(null);
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.login2fa("cid-1", "000000", null, "127.0.0.1"));
        assertEquals(401, e.getStatus());
    }

    @Test void required2faButNotBoundReturnsSetup() {
        when(twoFactor.isEnabled("agent", 42L)).thenReturn(false);
        when(security.agent2faRequired()).thenReturn(true);
        when(twoFactor.beginSetup("agent", 42L, "agent-test"))
                .thenReturn(java.util.Map.of("setup_token", "st-1"));
        var result = service.login("agent-test", "correct-password", "127.0.0.1");
        assertEquals(true, result.get("need_2fa_setup"));
        assertEquals("st-1", result.get("setup_token"));
        verify(tokens, never()).issue(anyLong(), anyString());
    }
}
