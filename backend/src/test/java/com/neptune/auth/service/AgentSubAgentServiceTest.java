package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentSubAgentServiceTest {
    private AgentMapper agents;
    private AgentLoginGuardService guard;
    private AgentSubAgentService service;

    @BeforeEach void setUp() {
        agents = mock(AgentMapper.class);
        guard = mock(AgentLoginGuardService.class);
        service = new AgentSubAgentService(agents, mock(AgentCardMapper.class), mock(AgentLedgerMapper.class),
                mock(AgentGenerateBatchMapper.class), guard);
        Agent root = agent(1L, null);
        Agent parent = agent(2L, 1L);
        Agent child = agent(3L, 2L);
        when(agents.selectById(1L)).thenReturn(root);
        when(agents.selectById(2L)).thenReturn(parent);
        when(agents.selectById(3L)).thenReturn(child);
    }

    @Test void anyAncestorCanClearPersistentFreeze() {
        var result = service.unlockLogin(1L, 3L);
        assertEquals(true, result.get("ok"));
        verify(guard).unfreeze(3L);
    }

    @Test void siblingAndSelfCannotClearFreeze() {
        Agent sibling = agent(4L, 2L);
        when(agents.selectById(4L)).thenReturn(sibling);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.unlockLogin(4L, 3L)).getStatus());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.unlockLogin(3L, 3L)).getStatus());
        verify(guard, never()).unfreeze(anyLong());
    }

    private static Agent agent(Long id, Long parentId) {
        Agent a = new Agent();
        a.setId(id);
        a.setParentId(parentId);
        a.setEnabled(1);
        a.setDeleted(0);
        return a;
    }
}
