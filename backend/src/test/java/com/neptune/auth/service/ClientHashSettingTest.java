package com.neptune.auth.service;

import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientHashSettingTest {
    @Test void defaultsOffAndReadsEachRequest() {
        SystemSettingMapper mapper = mock(SystemSettingMapper.class);
        ClientAccessSettings settings = new ClientAccessSettings(mapper);
        when(mapper.selectOne(any())).thenReturn(null);
        assertFalse(settings.clientHashEnforce());
        SystemSetting enabled = new SystemSetting();
        enabled.setKeyValue("1");
        when(mapper.selectOne(any())).thenReturn(enabled);
        assertTrue(settings.clientHashEnforce());
        enabled.setKeyValue("0");
        assertFalse(settings.clientHashEnforce());
        verify(mapper, times(3)).selectOne(any());
    }
}
