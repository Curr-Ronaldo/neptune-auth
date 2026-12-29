package com.neptune.auth.config;

import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.service.AgentLoginGuardService;
import com.neptune.auth.service.AgentPermissionService;
import com.neptune.auth.service.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AuthInterceptorPermissionMapTest {

    private static AuthInterceptor interceptor(TokenService tokens, AgentPermissionService perms,
                                                AgentMapper agents, AgentLoginGuardService guard) {
        return new AuthInterceptor(tokens, perms, agents, guard);
    }

    private static AuthInterceptor ready(AgentPermissionService perms) {
        TokenService tokens = mock(TokenService.class);
        AgentMapper agents = mock(AgentMapper.class);
        AgentLoginGuardService guard = mock(AgentLoginGuardService.class);
        when(tokens.verify("t")).thenReturn(new TokenService.Payload(7L, "a"));
        Agent a = new Agent();
        a.setId(7L);
        a.setEnabled(1);
        a.setMustChangePwd(0);
        when(agents.selectById(7L)).thenReturn(a);
        when(guard.isFrozen(7L)).thenReturn(false);
        return interceptor(tokens, perms, agents, guard);
    }

    private static void hit(String method, String path, String expectPerm) {
        AgentPermissionService perms = mock(AgentPermissionService.class);
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        req.addHeader("Authorization", "Bearer t");
        try {
            ready(perms).preHandle(req, new MockHttpServletResponse(), new Object());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        verify(perms).require(7L, expectPerm, "当前代理未分配该操作权限（" + expectPerm + "）");
    }

    @Test void subAgentsListRequiresView() {
        hit("GET", "/api/v1/agent/sub-agents", "subAgents:view");
    }

    @Test void subAgentsDetailIsAlsoView() {
        hit("GET", "/api/v1/agent/sub-agents/9/detail", "subAgents:view");
    }

    @Test void subAgentsCreateRequiresCreate() {
        hit("POST", "/api/v1/agent/sub-agents", "subAgents:create");
    }

    @Test void subAgentsPriceRequiresPrice() {
        hit("POST", "/api/v1/agent/sub-agents/9/price", "subAgents:price");
    }

    @Test void subAgentsTransferRequiresTransfer() {
        hit("POST", "/api/v1/agent/sub-agents/9/transfer", "subAgents:transfer");
    }

    @Test void subAgentsLimitsRequiresLimits() {
        hit("POST", "/api/v1/agent/sub-agents/9/limits", "subAgents:limits");
    }

    @Test void subAgentsResetPasswordRequiresResetPwd() {
        hit("POST", "/api/v1/agent/sub-agents/9/reset-password", "subAgents:resetPwd");
    }

    @Test void subAgentsToggleRequiresToggle() {
        hit("POST", "/api/v1/agent/sub-agents/9/toggle", "subAgents:toggle");
    }

    @Test void subAgentsUnlockLoginRequiresUnlock() {
        hit("POST", "/api/v1/agent/sub-agents/9/unlock-login", "subAgents:unlock");
    }

    @Test void cardTypesReadIsNotPermissionGated() {
        AgentPermissionService perms = mock(AgentPermissionService.class);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/agent/card-types");
        req.addHeader("Authorization", "Bearer t");
        try {
            ready(perms).preHandle(req, new MockHttpServletResponse(), new Object());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        verify(perms, never()).require(anyLong(), anyString(), anyString());
    }

    @Test void cardTypesCreateRequiresCreate() {
        hit("POST", "/api/v1/agent/card-types", "cardTypes:create");
    }

    @Test void cardTypesUpdateRequiresEdit() {
        hit("POST", "/api/v1/agent/card-types/update", "cardTypes:edit");
    }

    @Test void cardTypesToggleRequiresToggle() {
        hit("POST", "/api/v1/agent/card-types/toggle", "cardTypes:toggle");
    }
}
