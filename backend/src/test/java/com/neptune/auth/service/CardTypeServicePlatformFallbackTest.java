package com.neptune.auth.service;

import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CardTypeServicePlatformFallbackTest {

    private static AgentCardType type(long id, long agentId, String name) {
        AgentCardType t = new AgentCardType();
        t.setId(id);
        t.setAgentId(agentId);
        t.setName(name);
        t.setPrefix("P" + id);
        t.setDurationDays(30);
        t.setDurationHours(0);
        t.setPointsPerDay(BigDecimal.ONE);
        t.setUnitPrice(new BigDecimal("1.4000"));
        t.setOriginalPrice(new BigDecimal("1.4000"));
        t.setEnabled(1);
        t.setSortOrder(0);
        return t;
    }

    private static CardTypeService service(List<AgentCardType> types) {
        AgentCardTypeMapper typeMapper = mock(AgentCardTypeMapper.class);
        AgentCardMapper cardMapper = mock(AgentCardMapper.class);
        AgentMapper agentMapper = mock(AgentMapper.class);
        when(typeMapper.selectList(any())).thenReturn(types);
        when(cardMapper.selectList(any())).thenReturn(List.of());
        when(agentMapper.selectById(any())).thenReturn(null);
        return new CardTypeService(typeMapper, cardMapper, agentMapper);
    }

    @Test void fallbackReturnsPlatformTypesMarkedReadonly() {
        CardTypeService svc = service(List.of(type(10L, 0L, "平台月卡")));
        Map<String, Object> out = svc.list(3L, false);
        assertEquals(Boolean.TRUE, out.get("platform_fallback"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(1, items.size());
        assertEquals(10L, ((Number) items.get(0).get("id")).longValue());
        assertEquals(Boolean.TRUE, items.get(0).get("readonly"));
    }

    @Test void ownVisibleKeepsOwnTypesAndDoesNotFlagFallback() {
        CardTypeService svc = service(List.of(type(16L, 3L, "自有月卡")));
        Map<String, Object> out = svc.list(3L, true);
        assertEquals(Boolean.FALSE, out.get("platform_fallback"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(1, items.size());
        assertEquals(16L, ((Number) items.get(0).get("id")).longValue());
        assertEquals(Boolean.FALSE, items.get(0).get("readonly"));
    }

    @Test void adminListingIsNotMarkedAsFallback() {
        CardTypeService svc = service(List.of(type(10L, 0L, "平台月卡")));
        Map<String, Object> out = svc.list(null);
        assertEquals(Boolean.FALSE, out.get("platform_fallback"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(Boolean.FALSE, items.get(0).get("readonly"));
    }
}
