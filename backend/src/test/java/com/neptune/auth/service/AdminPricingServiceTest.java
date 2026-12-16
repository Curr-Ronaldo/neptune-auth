package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentLine;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentLineMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.mapper.PlatformCampaignMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminPricingServiceTest {

    @Test
    void platformPriceChangeSynchronizesCurrentAgentLineAndCardTypePrices() {
        AgentMapper agents = mock(AgentMapper.class);
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        AgentLineMapper lines = mock(AgentLineMapper.class);
        PlatformPricingLogMapper priceLogs = mock(PlatformPricingLogMapper.class);

        Agent root = new Agent();
        root.setId(2L);
        root.setParentId(1L);
        root.setUsername("root_agent");
        root.setUnitPrice(new BigDecimal("0.0800"));
        root.setDiscount(new BigDecimal("0.80"));

        Agent child = new Agent();
        child.setId(3L);
        child.setParentId(2L);
        child.setUsername("child_agent");
        child.setUnitPrice(new BigDecimal("0.1000"));
        child.setDiscount(new BigDecimal("1.00"));

        Agent lineRoot = new Agent();
        lineRoot.setId(4L);
        lineRoot.setParentId(1L);
        lineRoot.setUsername("line_agent");
        lineRoot.setUnitPrice(new BigDecimal("0.1200"));
        lineRoot.setDiscount(new BigDecimal("0.80"));

        Agent admin = new Agent();
        admin.setId(1L);
        admin.setUsername("admin");
        admin.setUnitPrice(new BigDecimal("0.0800"));

        AgentLine line = new AgentLine();
        line.setRootAgentId(4L);
        line.setBaseUnitPrice(new BigDecimal("0.1200"));

        AgentCardType type = new AgentCardType();
        type.setId(9L);
        type.setUnitPrice(new BigDecimal("0.1600"));
        type.setOriginalPrice(new BigDecimal("2.0000"));

        PlatformPricingLog currentPrice = new PlatformPricingLog();
        currentPrice.setNewPrice(new BigDecimal("0.0800"));
        when(priceLogs.selectOne(any())).thenReturn(currentPrice);
        when(agents.selectOne(any())).thenReturn(admin);
        when(agents.selectList(isNull())).thenReturn(List.of(admin, root, child, lineRoot));
        when(lines.selectList(isNull())).thenReturn(List.of(line));
        when(types.selectList(isNull())).thenReturn(List.of(type));

        AdminPricingService service = new AdminPricingService(
                agents,
                mock(AgentLedgerMapper.class),
                mock(AgentRechargeCodeMapper.class),
                priceLogs,
                mock(PlatformCampaignMapper.class),
                types,
                lines);

        Map<String, Object> result = service.setPricing(
                new BigDecimal("0.0700"), 1L, "admin", "基准价调整");

        assertEquals(new BigDecimal("0.0700"), root.getUnitPrice());
        assertEquals(new BigDecimal("0.0875"), child.getUnitPrice());
        assertEquals(new BigDecimal("0.1050"), lineRoot.getUnitPrice());
        assertEquals(new BigDecimal("0.0700"), admin.getUnitPrice());
        assertEquals(new BigDecimal("0.1050"), line.getBaseUnitPrice());
        assertEquals(new BigDecimal("0.1400"), type.getUnitPrice());
        assertEquals(new BigDecimal("1.7500"), type.getOriginalPrice());
        assertEquals(4, result.get("synced_agents"));
        assertEquals(1, result.get("synced_lines"));
        assertEquals(1, result.get("synced_card_types"));

        verify(agents).updateById(root);
        verify(agents).updateById(child);
        verify(agents).updateById(lineRoot);
        verify(agents).updateById(admin);
        verify(lines).updateById(line);
        verify(types).updateById(type);
        verify(priceLogs).insert(any(PlatformPricingLog.class));
    }
}
