package com.neptune.auth.service;

import com.neptune.auth.domain.entity.AgentPermission;
import com.neptune.auth.mapper.AgentPermissionMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AgentPermissionServiceTest {

    private static List<AgentPermission> rows(String... keys) {
        List<AgentPermission> out = new java.util.ArrayList<>();
        for (String k : keys) {
            AgentPermission p = new AgentPermission();
            p.setAgentId(2L);
            p.setPermKey(k);
            out.add(p);
        }
        return out;
    }

    private static AgentPermissionService withRows(List<AgentPermission> rows) {
        AgentPermissionMapper mapper = mock(AgentPermissionMapper.class);
        when(mapper.selectList(any())).thenReturn(rows);
        return new AgentPermissionService(mapper);
    }

    @Test void catalogContainsSubAgentsPageWithAllActions() {
        AgentPermissionService svc = withRows(List.of());
        assertTrue(svc.allKeys().containsAll(List.of(
                "subAgents:view", "subAgents:create", "subAgents:price", "subAgents:transfer",
                "subAgents:limits", "subAgents:resetPwd", "subAgents:toggle", "subAgents:unlock")));
    }

    @Test void catalogPlacesSubAgentsUnderAgentGroup() {
        AgentPermissionService svc = withRows(List.of());
        boolean found = false;
        for (Map<String, Object> g : svc.catalog()) {
            if ("agent".equals(g.get("key"))) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> pages = (List<Map<String, Object>>) g.get("pages");
                found = pages.stream().anyMatch(p -> "subAgents".equals(p.get("key")));
            }
        }
        assertTrue(found, "subAgents 页面必须挂在代理管理组");
    }

    @Test void hasAnyIsTrueWhenNotConfigured() {
        assertTrue(withRows(List.of()).hasAny(2L, "cardTypes"));
    }

    @Test void hasAnyIsFalseForNoneMarker() {
        assertFalse(withRows(rows(AgentPermissionService.NONE_MARKER)).hasAny(2L, "cardTypes"));
    }

    @Test void hasAnyIsTrueWhenWhitelistHasPageAction() {
        assertTrue(withRows(rows("dashboard:view", "cardTypes:view")).hasAny(2L, "cardTypes"));
    }

    @Test void hasAnyIsFalseWhenWhitelistLacksPage() {
        assertFalse(withRows(rows("dashboard:view", "subAgents:view")).hasAny(2L, "cardTypes"));
    }

    @Test void hasAnyDoesNotMatchPageKeyPrefixCollision() {
        // subAgents:view 不应让 "subAgentsExtra" 之类的页面反射命中
        assertFalse(withRows(rows("subAgents:view")).hasAny(2L, "subAgentsExtra"));
    }
}
