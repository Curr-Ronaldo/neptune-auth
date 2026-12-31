package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Admin;
import com.neptune.auth.mapper.AdminMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminPasswordChangeTest {
    @Test void correctCurrentPasswordPersistsHashAndAcceptsNewLogin() {
        AdminMapper mapper = mock(AdminMapper.class);
        AdminTokenService tokens = mock(AdminTokenService.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        Admin admin = new Admin();
        admin.setId(7L);
        admin.setUsername("test_admin");
        admin.setRole("superadmin");
        admin.setEnabled(1);
        admin.setPassword(encoder.encode("CurrentTest123"));
        when(mapper.selectById(7L)).thenReturn(admin);
        when(mapper.selectOne(any())).thenReturn(admin);
        AdminAuthService service = new AdminAuthService(mapper, tokens, mock(AgentLoginLockService.class), mock(SecuritySettings.class), mock(TwoFactorService.class));
        service.changePassword(7L, "CurrentTest123", "Changed!Test456");
        verify(mapper).updateById(admin);
        assertNotEquals("Changed!Test456", admin.getPassword());
        assertTrue(encoder.matches("Changed!Test456", admin.getPassword()));
        assertFalse(encoder.matches("CurrentTest123", admin.getPassword()));
        assertEquals(true, service.login("test_admin", "Changed!Test456", "127.0.0.1").get("ok"));
        assertThrows(BusinessException.class,
                () -> service.login("test_admin", "CurrentTest123", "127.0.0.1"));
    }

    @Test void wrongCurrentPasswordLeavesStoredHashUntouched() {
        AdminMapper mapper = mock(AdminMapper.class);
        Admin admin = new Admin();
        String hash = new BCryptPasswordEncoder().encode("CurrentTest123");
        admin.setPassword(hash);
        when(mapper.selectById(7L)).thenReturn(admin);
        AdminAuthService service = new AdminAuthService(mapper, mock(AdminTokenService.class), mock(AgentLoginLockService.class), mock(SecuritySettings.class), mock(TwoFactorService.class));
        assertThrows(BusinessException.class,
                () -> service.changePassword(7L, "WrongTest123", "ChangedTest456"));
        assertEquals(hash, admin.getPassword());
        verify(mapper, never()).updateById(any(Admin.class));
    }

    @Test void shortNewPasswordIsRejectedBeforeWrite() {
        AdminMapper mapper = mock(AdminMapper.class);
        AdminAuthService service = new AdminAuthService(mapper, mock(AdminTokenService.class), mock(AgentLoginLockService.class), mock(SecuritySettings.class), mock(TwoFactorService.class));
        assertThrows(BusinessException.class,
                () -> service.changePassword(7L, "CurrentTest123", "short"));
        verifyNoInteractions(mapper);
    }
}
