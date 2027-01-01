package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 管理端卡密类型的库存范围：平台自有卡型只统计平台自己生成的卡。 */
class AdminQueryServiceCardTypeStockTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Agent.class);
        TableInfoHelper.initTableInfo(assistant, AgentCard.class);
        TableInfoHelper.initTableInfo(assistant, AgentCardType.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void platformCardTypeStockFiltersByPlatformOwner() {
        AgentMapper agents = mock(AgentMapper.class);
        AgentCardMapper cards = mock(AgentCardMapper.class);
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        when(agents.selectList(any())).thenReturn(List.of());
        when(types.selectList(any())).thenReturn(List.of(platformType()));
        when(cards.selectList(any())).thenReturn(List.of());

        new AdminQueryService(agents, cards, types, mock(AgentGenerateBatchMapper.class),
                mock(AgentRedeemOrderMapper.class), mock(AgentRechargeCodeMapper.class),
                mock(ClientUserMapper.class)).cardTypes(null, true);

        ArgumentCaptor<Wrapper<AgentCard>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(cards).selectList(captor.capture());
        String sql = captor.getValue().getSqlSegment().toLowerCase();
        assertTrue(sql.contains("agent_id"));
        var wrapper = (com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) captor.getValue();
        assertTrue(wrapper.getParamNameValuePairs().containsValue(1L));
        assertTrue(wrapper.getParamNameValuePairs().containsValue("unused"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void unscopedCardTypeStockKeepsGlobalCount() {
        AgentMapper agents = mock(AgentMapper.class);
        AgentCardMapper cards = mock(AgentCardMapper.class);
        AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
        when(agents.selectList(any())).thenReturn(List.of());
        when(types.selectList(any())).thenReturn(List.of(platformType()));
        when(cards.selectList(any())).thenReturn(List.of());

        new AdminQueryService(agents, cards, types, mock(AgentGenerateBatchMapper.class),
                mock(AgentRedeemOrderMapper.class), mock(AgentRechargeCodeMapper.class),
                mock(ClientUserMapper.class)).cardTypes(null, false);

        ArgumentCaptor<Wrapper<AgentCard>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(cards).selectList(captor.capture());
        assertFalse(captor.getValue().getSqlSegment().toLowerCase().contains("agent_id"));
    }

    private static AgentCardType platformType() {
        AgentCardType type = new AgentCardType();
        type.setId(10L);
        type.setName("天卡");
        type.setAgentId(0L);
        type.setDurationDays(1);
        return type;
    }
}
