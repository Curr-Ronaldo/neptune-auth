package com.neptune.auth.service;

import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentGenerateBatch;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CardHourDurationTest {

    @Test
    void createHourCardTypeCalculatesPriceAndPointsByHours() {
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        when(types.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            AgentCardType t = inv.getArgument(0);
            t.setId(99L);
            return 1;
        }).when(types).insert(any(AgentCardType.class));

        CardTypeService service = new CardTypeService(types, mock(AgentCardMapper.class), mock(AgentMapper.class));
        Map<String, Object> result = service.create(4L, "2小时卡", "H2", 0, 2,
                new BigDecimal("1.00"), new BigDecimal("0.50"), null, true, false);

        @SuppressWarnings("unchecked")
        Map<String, Object> item = (Map<String, Object>) result.get("item");
        assertEquals(2, item.get("duration_hours"));
        assertEquals(0, new BigDecimal(String.valueOf(item.get("total_hours"))).compareTo(new BigDecimal("2")));
        assertEquals(new BigDecimal("1.00"), item.get("price"));
        assertEquals(new BigDecimal("2.00"), item.get("points_cost"));
    }

    @Test
    void generateHourCardChargesByTotalHoursAndSnapshotsHours() {
        AgentMapper agents = mock(AgentMapper.class);
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        AgentCardMapper cards = mock(AgentCardMapper.class);
        AgentGenerateBatchMapper batches = mock(AgentGenerateBatchMapper.class);
        AgentLedgerMapper ledger = mock(AgentLedgerMapper.class);

        Agent root = new Agent();
        root.setId(2L);
        root.setParentId(1L);
        root.setUsername("root_agent");
        root.setEnabled(1);
        root.setBalance(new BigDecimal("100.00"));
        root.setMaxBatch(500);
        root.setUnitPrice(new BigDecimal("0.0700"));
        root.setDiscount(new BigDecimal("0.80"));

        AgentCardType type = new AgentCardType();
        type.setId(9L);
        type.setAgentId(0L);
        type.setEnabled(1);
        type.setDurationDays(0);
        type.setDurationHours(2);
        type.setPointsPerDay(BigDecimal.ONE);
        type.setUnitPrice(new BigDecimal("0.5000"));

        when(agents.selectById(2L)).thenReturn(root);
        when(agents.selectOne(any())).thenReturn(root);
        when(types.selectById(9L)).thenReturn(type);

        CardService service = new CardService(agents, types, cards, batches, ledger,
                mock(LogService.class), mock(PlatformPricingLogMapper.class),
                mock(PricingScopeService.class), mock(ClientLoginGuardService.class),
                mock(AgentPermissionService.class), mock(ClientUserMapper.class));

        Map<String, Object> result = service.generate(2L, 9L, 1);
        assertEquals(new BigDecimal("0.11"), result.get("amount"));
        assertEquals(2L, result.get("total_hours"));

        ArgumentCaptor<AgentGenerateBatch> batch = ArgumentCaptor.forClass(AgentGenerateBatch.class);
        verify(batches).insert(batch.capture());
        assertEquals(0, batch.getValue().getDaysEach());
        assertEquals(2, batch.getValue().getHoursEach());

        ArgumentCaptor<AgentCard> card = ArgumentCaptor.forClass(AgentCard.class);
        verify(cards).insert(card.capture());
        assertEquals(0, card.getValue().getDurationDays());
        assertEquals(2, card.getValue().getDurationHours());
        assertEquals(2, card.getValue().totalHours());
    }

    @Test
    void agentCardTypeListShowsEffectiveBillingPrice() {
        AgentMapper agents = mock(AgentMapper.class);
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        AgentCardMapper cards = mock(AgentCardMapper.class);

        Agent agent = new Agent();
        agent.setId(778812L);
        agent.setParentId(null);
        agent.setUsername("agent778812");
        agent.setEnabled(1);
        agent.setUnitPrice(new BigDecimal("0.0700"));
        agent.setDiscount(new BigDecimal("0.40"));

        AgentCardType type = new AgentCardType();
        type.setId(9L);
        type.setAgentId(778812L);
        type.setEnabled(1);
        type.setDurationDays(30);
        type.setDurationHours(0);
        type.setPointsPerDay(BigDecimal.ONE);
        // 折扣变更前留下的旧快照（0.07 × 0.6 = 0.042）
        type.setUnitPrice(new BigDecimal("0.0420"));
        type.setOriginalPrice(new BigDecimal("2.0000"));

        when(agents.selectById(778812L)).thenReturn(agent);
        when(types.selectList(any())).thenReturn(java.util.List.of(type));
        when(cards.selectList(any())).thenReturn(java.util.List.of());

        CardTypeService service = new CardTypeService(types, cards, agents);
        @SuppressWarnings("unchecked")
        Map<String, Object> out = service.list(778812L);
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> items = (java.util.List<Map<String, Object>>) out.get("items");
        Map<String, Object> item = items.get(0);

        // 4 折后实际提卡价 0.028/小时，30 天 = 20.16，而不是旧快照的 30.24
        assertEquals(0, new BigDecimal(String.valueOf(item.get("unit_price")))
                .compareTo(new BigDecimal("0.028")));
        assertEquals(new BigDecimal("20.16"), item.get("price"));
    }
}
