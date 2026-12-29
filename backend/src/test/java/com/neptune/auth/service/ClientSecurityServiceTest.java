package com.neptune.auth.service;

import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.mapper.ClientBanMapper;
import com.neptune.auth.mapper.ClientLoginLogMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ClientSecurityServiceTest {

    @Test
    void renewStartsFromNowInsteadOfOldExpiry() {
        ClientSessionMapper sessionMapper = mock(ClientSessionMapper.class);
        ClientSession session = new ClientSession();
        session.setId(1L);
        session.setKicked(0);
        session.setExpireAt(LocalDateTime.now().plusHours(10));
        when(sessionMapper.selectById(1L)).thenReturn(session);
        when(sessionMapper.updateById(any(ClientSession.class))).thenReturn(1);

        ClientSecurityService service = new ClientSecurityService(
                mock(ClientBanMapper.class), sessionMapper,
                mock(ClientLoginLogMapper.class), mock(ClientUserMapper.class));

        LocalDateTime before = LocalDateTime.now();
        ClientSession renewed = service.renew(1L, 180);
        LocalDateTime after = LocalDateTime.now();

        assertNotNull(renewed);
        assertTrue(renewed.getExpireAt().isAfter(before.plusSeconds(179)));
        assertTrue(renewed.getExpireAt().isBefore(after.plusSeconds(181)));
        verify(sessionMapper).updateById(session);
    }
}
