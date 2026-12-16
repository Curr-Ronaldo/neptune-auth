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
    private AgentAuthService service;
    private Agent agent;

    @BeforeEach void setUp() {
        agents = mock(AgentMapper.class);
        tokens = mock(TokenService.class);
        logs = mock(LogService.class);
        guard = mock(AgentLoginGuardService.class);
        service = new AgentAuthService(agents, tokens, logs, mock(AgentPermissionService.class), guard);
        agent = new Agent();
        agent.setId(42L);
        agent.setUsername("agent-test");
        agent.setPassword(new BCryptPasswordEncoder().encode("correct-password"));
        agent.setEnabled(1);
        when(agents.selectOne(any(LambdaQueryWrapper.class))).thenReturn(agent);
        when(tokens.issue(42L, "agent-test")).thenReturn("test-token");
        when(tokens.getExpireSeconds()).thenReturn(3600L);
        when(guard.isFrozen(42L)).thenReturn(false);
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
    }

    @Test void unknownUsernameDoesNotCreateAgentFailureState() {
        when(agents.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        BusinessException failure = assertThrows(BusinessException.class,
                () -> service.login("missing", "wrong-password", "127.0.0.1"));
        assertEquals(401, failure.getStatus());
        verifyNoInteractions(guard);
    }
}
