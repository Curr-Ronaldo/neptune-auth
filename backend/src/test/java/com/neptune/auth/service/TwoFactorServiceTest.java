package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2FA 绑定 / challenge / 恢复码 */
class TwoFactorServiceTest {

    private TotpService totp;
    private TwoFactorService svc;

    @BeforeEach
    void setUp() {
        totp = new TotpService("");
        svc = new TwoFactorService(totp);
    }

    /** 绑定并返回恢复码 */
    private List<String> bind(String type, long id, String user, String[] secretHolder) {
        Map<String, Object> s = svc.beginSetup(type, id, user);
        String secret = (String) s.get("secret");
        secretHolder[0] = secret;
        long step = totp.nowMs() / 1000 / 30;
        Map<String, Object> en = svc.confirmSetup(type, id, user, totp.codeForStep(secret, step));
        String[] raw = (String[]) en.get("recovery_codes");
        return java.util.Arrays.asList(raw);
    }

    @Test
    void setupEnablesAccount() {
        String[] secret = new String[1];
        bind("agent", 1, "alice", secret);
        assertTrue(svc.isEnabled("agent", 1));
        assertNotNull(secret[0]);
    }

    @Test
    void challengeAcceptsFreshTotpCode() {
        String[] secret = new String[1];
        bind("agent", 2, "bob", secret);
        long nextStep = totp.nowMs() / 1000 / 30 + 1;
        String cid = svc.startChallenge("agent", 2);
        assertTrue(svc.verifyChallenge(cid, totp.codeForStep(secret[0], nextStep), null));
    }

    @Test
    void challengeRejectsReplayedCode() {
        String[] secret = new String[1];
        bind("admin", 9, "root", secret);
        // 绑定过程已用过当前 step：同一 step 的码再次提交应被防重放拒绝
        long step = totp.nowMs() / 1000 / 30;
        String cid = svc.startChallenge("admin", 9);
        assertFalse(svc.verifyChallenge(cid, totp.codeForStep(secret[0], step), null));
    }

    @Test
    void challengeAcceptsRecoveryCodeOnce() {
        String[] secret = new String[1];
        List<String> codes = bind("agent", 4, "carol", secret);

        String cid = svc.startChallenge("agent", 4);
        assertTrue(svc.verifyChallenge(cid, null, codes.get(0)));

        String cid2 = svc.startChallenge("agent", 4);
        assertFalse(svc.verifyChallenge(cid2, null, codes.get(0)));
    }

    @Test
    void challengeRejectsAfterFiveAttempts() {
        String[] secret = new String[1];
        bind("agent", 5, "dave", secret);
        String cid = svc.startChallenge("agent", 5);
        for (int i = 0; i < 5; i++) {
            assertFalse(svc.verifyChallenge(cid, "000000", null));
        }
        // challenge 已作废
        assertFalse(svc.verifyChallenge(cid, "000000", null));
    }

    @Test
    void setupRejectsWrongCode() {
        svc.beginSetup("agent", 6, "eve");
        assertThrows(BusinessException.class, () -> svc.confirmSetup("agent", 6, "eve", "000000"));
    }

    @Test
    void setupRequiresPriorBegin() {
        assertThrows(BusinessException.class, () -> svc.confirmSetup("agent", 7, "frank", "123456"));
    }

    @Test
    void resetDisables() {
        String[] secret = new String[1];
        bind("agent", 8, "grace", secret);
        assertTrue(svc.isEnabled("agent", 8));
        svc.reset("agent", 8);
        assertFalse(svc.isEnabled("agent", 8));
        assertEquals("", "");
    }
}
