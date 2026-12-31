package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 2FA 绑定 / challenge / 恢复码（DB 版，JdbcTemplate 用 mock） */
class TwoFactorServiceTest {

    private TotpService totp;
    private JdbcTemplate jdbc;
    private TwoFactorService svc;

    @BeforeEach
    void setUp() {
        totp = new TotpService("");
        jdbc = mock(JdbcTemplate.class);
        svc = new TwoFactorService(totp, jdbc);
    }

    @Test
    void beginSetupReturnsUriAndToken() {
        Map<String, Object> out = svc.beginSetup("agent", 1, "alice");
        assertNotNull(out.get("setup_token"));
        assertNotNull(out.get("secret"));
        assertTrue(String.valueOf(out.get("otpauth_uri")).startsWith("otpauth://totp/RankPUBG:alice?"));
        assertNotNull(svc.setupSession(String.valueOf(out.get("setup_token"))));
    }

    @Test
    void confirmSetupRejectsWrongCode() {
        Map<String, Object> out = svc.beginSetup("agent", 1, "alice");
        assertThrows(BusinessException.class,
                () -> svc.confirmSetup(String.valueOf(out.get("setup_token")), "000000"));
    }

    @Test
    void confirmSetupPersistsEncryptedSecretAndRecoveryCodes() {
        Map<String, Object> out = svc.beginSetup("agent", 2, "bob");
        String token = String.valueOf(out.get("setup_token"));
        String secret = String.valueOf(out.get("secret"));
        long step = totp.nowMs() / 1000 / 30;
        Map<String, Object> done = svc.confirmSetup(token, totp.codeForStep(secret, step));

        String[] codes = (String[]) done.get("recovery_codes");
        assertEquals(10, codes.length);

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("INSERT INTO account_2fa"),
                args.capture(), args.capture(), args.capture(), args.capture(), args.capture());
        // secret 以密文入库，不应等于明文
        List<Object> captured = args.getAllValues();
        assertFalse(String.valueOf(captured.get(2)).equals(secret));
        // 恢复码以 SHA-256 存库，不存明文
        String stored = String.valueOf(captured.get(4));
        assertFalse(stored.contains(codes[0]));
    }

    @Test
    void confirmSetupTwiceWithSameTokenFails() {
        Map<String, Object> out = svc.beginSetup("agent", 3, "carol");
        String token = String.valueOf(out.get("setup_token"));
        String secret = String.valueOf(out.get("secret"));
        long step = totp.nowMs() / 1000 / 30;
        svc.confirmSetup(token, totp.codeForStep(secret, step));
        assertThrows(BusinessException.class,
                () -> svc.confirmSetup(token, totp.codeForStep(secret, step)));
    }

    @Test
    void challengeCancelRemovesIt() {
        String cid = svc.startChallenge("agent", 1, "alice");
        assertNotNull(cid);
        svc.cancelChallenge(cid);
        assertNull(svc.verifyChallenge(cid, "000000", null));
    }

    @Test
    void resetClearsChallengeSessions() {
        svc.reset("agent", 1);
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("DELETE FROM account_2fa"),
                eq("agent"), eq(1L));
    }

    @Test
    void isEnabledQueriesDb() {
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("SELECT COUNT(*) FROM account_2fa"),
                eq(Integer.class), eq("agent"), eq(1L))).thenReturn(1);
        assertTrue(svc.isEnabled("agent", 1));
    }
}
