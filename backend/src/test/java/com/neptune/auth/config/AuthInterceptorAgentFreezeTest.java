package com.neptune.auth.config;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.service.AgentLoginGuardService;
import com.neptune.auth.service.AgentPermissionService;
import com.neptune.auth.service.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthInterceptorAgentFreezeTest {
    @Test void frozenAgentCannotUsePreviouslyIssuedToken() {
        TokenService tokens = mock(TokenService.class);
        AgentPermissionService permissions = mock(AgentPermissionService.class);
        AgentMapper agents = mock(AgentMapper.class);
        AgentLoginGuardService guard = mock(AgentLoginGuardService.class);
        Agent agent = new Agent();
        agent.setId(71L);
        agent.setEnabled(1);
        agent.setMustChangePwd(0);
        when(tokens.verify("valid-token")).thenReturn(new TokenService.Payload(71L, "agent"));
        when(agents.selectById(71L)).thenReturn(agent);
        when(guard.isFrozen(71L)).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/agent/me");
        request.addHeader("Authorization", "Bearer valid-token");
        AuthInterceptor interceptor = new AuthInterceptor(tokens, permissions, agents, guard);

        BusinessException error = assertThrows(BusinessException.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));
        assertEquals(403, error.getStatus());
        verify(permissions, never()).require(anyLong(), anyString(), anyString());
    }
}
