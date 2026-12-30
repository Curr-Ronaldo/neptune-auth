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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CardServicePricingTest {

    @Test
    void topAgentCardGenerationChargesPlatformPriceAfterDiscount() {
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
        type.setDurationDays(1);
        type.setPointsPerDay(BigDecimal.ONE);
        type.setUnitPrice(new BigDecimal("0.5000"));

        when(agents.selectById(2L)).thenReturn(root);
        when(agents.selectOne(any())).thenReturn(root);
        when(types.selectById(9L)).thenReturn(type);

        CardService service = new CardService(
                agents,
                types,
                cards,
                batches,
                ledger,
                mock(LogService.class),
                mock(PlatformPricingLogMapper.class),
                mock(PricingScopeService.class),
                mock(ClientLoginGuardService.class),
                mock(AgentPermissionService.class),
                mock(ClientUserMapper.class));

        Map<String, Object> result = service.generate(2L, 9L, 1);

        assertEquals(new BigDecimal("0.0560"), result.get("unit_price"));
        assertEquals(new BigDecimal("1.34"), result.get("amount"));
        assertEquals(new BigDecimal("98.66"), root.getBalance());

        ArgumentCaptor<AgentGenerateBatch> batch = ArgumentCaptor.forClass(AgentGenerateBatch.class);
        verify(batches).insert(batch.capture());
        assertEquals(new BigDecimal("0.0560"), batch.getValue().getUnitPrice());
        assertEquals(new BigDecimal("1.34"), batch.getValue().getAmount());

        ArgumentCaptor<AgentCard> card = ArgumentCaptor.forClass(AgentCard.class);
        verify(cards).insert(card.capture());
        assertEquals(new BigDecimal("0.0560"), card.getValue().getUnitPrice());

        ArgumentCaptor<AgentLedger> entry = ArgumentCaptor.forClass(AgentLedger.class);
        verify(ledger).insert(entry.capture());
        assertEquals(new BigDecimal("-1.34"), entry.getValue().getAmount());
        assertEquals(new BigDecimal("0.0560"), entry.getValue().getUnitPrice());
    }
}
