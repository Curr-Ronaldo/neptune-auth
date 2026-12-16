package com.neptune.auth.service;

import com.neptune.auth.mapper.AdminDashboardMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminDashboardServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void keepsDecimalsFillsThirtyShanghaiDaysAndUsesConfiguredHeartbeatWindow() {
        AdminDashboardMapper mapper = mock(AdminDashboardMapper.class);
        ClientMetaService meta = mock(ClientMetaService.class);
        when(meta.onlineWindowSeconds()).thenReturn(630L);
        when(mapper.agentSummary()).thenReturn(Map.of("balance_pool", new BigDecimal("25.61")));
        when(mapper.agentCreationSummary(any(), any(), any())).thenReturn(Map.of());
        when(mapper.cardSummary(any(), any(), any(), any())).thenReturn(Map.of("terminals_total", 3L));
        when(mapper.userSummary(any(), any(), any(), any(), any(), any(), any())).thenReturn(Map.of("total", 4L));
        when(mapper.ledgerSummary(any(), any(), any(), any())).thenReturn(Map.of(
                "revenue_total", new BigDecimal("10.75"), "refund_total", new BigDecimal("1.25")));
        when(mapper.ledgerTrend(any(), any())).thenAnswer(call -> {
            LocalDateTime first = call.getArgument(0);
            return List.of(Map.of("day", java.sql.Date.valueOf(first.toLocalDate()), "revenue", new BigDecimal("2.75")));
        });

        Map<String, Object> result = new AdminDashboardService(mapper, meta).overview();
        assertEquals(new BigDecimal("10.75"), result.get("revenue_total"));
        assertEquals(new BigDecimal("9.50"), result.get("net_spend_total"));
        assertEquals(new BigDecimal("25.61"), result.get("balance_pool"));
        assertEquals(3L, result.get("terminals_total"));
        assertEquals(630L, result.get("online_window_seconds"));
        List<Map<String, Object>> trend = (List<Map<String, Object>>) result.get("trend");
        assertEquals(30, trend.size());
        assertEquals(new BigDecimal("2.75"), trend.getFirst().get("revenue"));
        assertEquals(BigDecimal.ZERO, trend.getLast().get("revenue"));
        assertEquals(0L, trend.getLast().get("registrations"));

        ArgumentCaptor<LocalDateTime> now = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> onlineSince = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> today = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> tomorrow = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).userSummary(now.capture(), any(), onlineSince.capture(), today.capture(), tomorrow.capture(), any(), any());
        assertEquals(now.getValue().minusSeconds(630), onlineSince.getValue());
        assertEquals(now.getValue().toLocalDate().atStartOfDay(), today.getValue());
        assertEquals(today.getValue().plusDays(1), tomorrow.getValue());
        assertEquals(LocalDateTime.now(ZoneId.of("Asia/Shanghai")).toLocalDate(), now.getValue().toLocalDate());
        assertEquals(today.getValue().minusDays(29).toLocalDate().toString(), trend.getFirst().get("date"));
        assertEquals(today.getValue().toLocalDate().toString(), trend.getLast().get("date"));
    }
}
