package com.neptune.auth.service;

import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentTier;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentTierMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentTierServiceTest {

    private AgentTier tier(int level, String discount, String threshold) {
        AgentTier t = new AgentTier();
        t.setLevel(level);
        t.setName("L" + level);
        t.setDiscount(new BigDecimal(discount));
        t.setThreshold(new BigDecimal(threshold));
        t.setMaxBatch(500);
        t.setCanCreateType(1);
        return t;
    }

    private AgentTierService service(AgentTierMapper tierMapper) {
        return new AgentTierService(tierMapper, mock(AgentMapper.class), mock(SystemSettingMapper.class));
    }

    @Test
    void resolveTierPicksLowestDiscountWhenL1IsHighest() {
        AgentTierMapper tierMapper = mock(AgentTierMapper.class);
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1, "0.40", "5000"),
                tier(2, "0.45", "1000"),
                tier(3, "0.50", "0")));

        AgentTier target = service(tierMapper).resolveTier(new BigDecimal("5000"));

        assertEquals(1, target.getLevel());
        assertEquals(new BigDecimal("0.40"), target.getDiscount());
    }

    @Test
    void promoteL3ToL2WhenOnlyL2ThresholdReached() {
        AgentTierMapper tierMapper = mock(AgentTierMapper.class);
        when(tierMapper.selectList(any())).thenReturn(List.of(
                tier(1, "0.40", "5000"),
                tier(2, "0.45", "1000"),
                tier(3, "0.50", "0")));
        AgentMapper agentMapper = mock(AgentMapper.class);
        when(agentMapper.updateById(any(Agent.class))).thenReturn(1);
        AgentTierService service = new AgentTierService(
                tierMapper, agentMapper, mock(SystemSettingMapper.class));

        Agent agent = new Agent();
        agent.setId(7L);
        agent.setUsername("agent7");
        agent.setDiscount(new BigDecimal("0.50"));
        agent.setTotalRecharge(new BigDecimal("2000"));
        agent.setManualTier(0);

        var result = service.promoteIfEligible(agent);

        assertEquals(2, result.get("tier_level"));
        assertEquals(new BigDecimal("0.45"), agent.getDiscount());
    }
}
