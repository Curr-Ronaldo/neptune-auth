package com.neptune.auth.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TOTP 算法（RFC 6238）与 secret 加解密 */
class TotpServiceTest {

    private final TotpService totp = new TotpService("");

    @Test
    void rfc6238Vector() {
        // RFC 6238 附录 B：seed=12345678901234567890，T=59s → 94287082（取后 6 位 287082）
        String secret = TotpService.base32Encode("12345678901234567890".getBytes());
        String code = totp.codeForStep(secret, 59 / 30);
        assertEquals("287082", code);
    }

    @Test
    void verifyAcceptsAdjacentStep() {
        String secret = totp.newSecret();
        long now = 1_700_000_000_000L;
        long step = now / 1000 / 30;
        String prev = totp.codeForStep(secret, step - 1);
        assertEquals(step - 1, totp.verifyStep(secret, prev, now));
        String next = totp.codeForStep(secret, step + 1);
        assertEquals(step + 1, totp.verifyStep(secret, next, now));
    }

    @Test
    void wrongCodeReturnsMinusOne() {
        String secret = totp.newSecret();
        assertEquals(-1, totp.verifyStep(secret, "000000", 1_700_000_000_000L));
        assertEquals(-1, totp.verifyStep(secret, "abc", 1_700_000_000_000L));
    }

    @Test
    void secretRoundTrip() {
        TotpService withKey = new TotpService(java.util.Base64.getEncoder().encodeToString(new byte[32]));
        String secret = withKey.newSecret();
        String enc = withKey.encryptSecret(secret);
        assertFalse(enc.contains(secret));
        assertEquals(secret, withKey.decryptSecret(enc));
    }

    @Test
    void recoveryCodesAreUniqueAndHex() {
        String[] codes = totp.newRecoveryCodes(10);
        assertEquals(10, codes.length);
        java.util.Set<String> set = new java.util.HashSet<>(java.util.Arrays.asList(codes));
        assertEquals(10, set.size());
        for (String c : codes) assertTrue(c.matches("[0-9a-f]{10}"));
    }

    @Test
    void otpauthUriShape() {
        String uri = totp.otpauthUri("RankPUBG", "admin", "ABC");
        assertTrue(uri.startsWith("otpauth://totp/RankPUBG:admin?"));
        assertTrue(uri.contains("secret=ABC"));
        assertTrue(uri.contains("algorithm=SHA1"));
        assertNotNull(uri);
    }
}
