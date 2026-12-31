package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCardType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 卡密类型「一机一次」占用逻辑 */
class CardTypeMachineLockServiceTest {

    private JdbcTemplate jdbc;
    private CardTypeMachineLockService svc;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        svc = new CardTypeMachineLockService(jdbc);
    }

    private static AgentCardType type(int once) {
        AgentCardType t = new AgentCardType();
        t.setId(7L);
        t.setOncePerMachine(once);
        return t;
    }

    @Test
    void switchOffSkipsDb() {
        svc.claim(type(0), "m1", 1L, 2L);
        verifyNoInteractions(jdbc);
    }

    @Test
    void firstActivationClaimsSlot() {
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM agent_card"), eq(Integer.class),
                eq(7L), eq(1L), eq("M1"))).thenReturn(0);
        when(jdbc.update(contains("INSERT IGNORE INTO card_type_machine_lock"),
                any(), any(), any(), any(), any())).thenReturn(1);

        svc.claim(type(1), " m1 ", 1L, 2L);

        verify(jdbc).update(contains("INSERT IGNORE INTO card_type_machine_lock"),
                eq(7L), eq("M1"), eq(1L), eq(2L), any());
    }

    @Test
    void historicalActivationOnSameMachineBlocks() {
        AgentCardType t = type(1);
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM agent_card"), eq(Integer.class),
                eq(7L), eq(1L), eq("M1"))).thenReturn(1);

        BusinessException e = assertThrows(BusinessException.class,
                () -> svc.claim(t, "m1", 1L, 2L));
        verify(jdbc, never()).update(contains("INSERT IGNORE INTO card_type_machine_lock"),
                any(), any(), any(), any(), any());
        org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains("只能激活一次"));
    }

    @Test
    void concurrentClaimByOtherCardBlocks() {
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM agent_card"), eq(Integer.class),
                eq(7L), eq(1L), eq("M1"))).thenReturn(0);
        when(jdbc.update(contains("INSERT IGNORE INTO card_type_machine_lock"),
                any(), any(), any(), any(), any())).thenReturn(0);
        when(jdbc.query(contains("SELECT card_id FROM card_type_machine_lock"),
                any(RowMapper.class), eq(7L), eq("M1"))).thenReturn(List.of(3L));

        assertThrows(BusinessException.class, () -> svc.claim(type(1), "m1", 1L, 2L));
    }

    @Test
    void sameCardReactivationAllowed() {
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM agent_card"), eq(Integer.class),
                eq(7L), eq(1L), eq("M1"))).thenReturn(0);
        when(jdbc.update(contains("INSERT IGNORE INTO card_type_machine_lock"),
                any(), any(), any(), any(), any())).thenReturn(0);
        when(jdbc.query(contains("SELECT card_id FROM card_type_machine_lock"),
                any(RowMapper.class), eq(7L), eq("M1"))).thenReturn(List.of(1L));

        assertDoesNotThrow(() -> svc.claim(type(1), "m1", 1L, 2L));
    }
}
