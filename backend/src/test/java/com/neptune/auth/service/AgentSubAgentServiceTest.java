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

    @Test void adminDetailReadsLatestDiscountWithoutChangingBasePrice() {
        Agent target = agents.selectById(3L);
        target.setUnitPrice(new java.math.BigDecimal("0.0700"));
        target.setDiscount(new java.math.BigDecimal("0.20"));
        var first = (java.util.Map<?, ?>) service.detailForAdmin(3L).get("account");
        assertEquals(new java.math.BigDecimal("0.20"), first.get("discount"));
        assertEquals(new java.math.BigDecimal("0.0700"), first.get("unit_price"));
        target.setDiscount(new java.math.BigDecimal("0.30"));
        var second = (java.util.Map<?, ?>) service.detailForAdmin(3L).get("account");
        assertEquals(new java.math.BigDecimal("0.30"), second.get("discount"));
    }

    @Test void subAgentPriceMayEqualRootEffectivePrice() {
        Agent root = agent(10L, null);
        root.setUsername("root10");
        root.setUnitPrice(new java.math.BigDecimal("0.0700"));
        root.setDiscount(new java.math.BigDecimal("0.40"));
        when(agents.selectById(10L)).thenReturn(root);
        when(agents.selectCount(any())).thenReturn(0L);

        // 总代理提卡价 = 0.07 × 0.4 = 0.028；下级按同价创建
        var result = service.create(10L, "subagent1", "secret1",
                new java.math.BigDecimal("0.028"), null);
        assertEquals(true, result.get("ok"));
        assertEquals(0, new java.math.BigDecimal(String.valueOf(result.get("unit_price")))
                .compareTo(new java.math.BigDecimal("0.028")));
    }

    @Test void subAgentPriceBelowRootEffectivePriceRejected() {
        Agent root = agent(10L, null);
        root.setUsername("root10");
        root.setUnitPrice(new java.math.BigDecimal("0.0700"));
        root.setDiscount(new java.math.BigDecimal("0.40"));
        when(agents.selectById(10L)).thenReturn(root);
        when(agents.selectCount(any())).thenReturn(0L);

        var ex = assertThrows(BusinessException.class, () -> service.create(10L, "subagent1", "secret1",
                new java.math.BigDecimal("0.027"), null));
        assertTrue(ex.getMessage().contains("不能低于"));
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
