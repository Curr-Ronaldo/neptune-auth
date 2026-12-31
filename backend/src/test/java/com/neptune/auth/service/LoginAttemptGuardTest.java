package com.neptune.auth.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 登录失败计数 / IP 封禁 / 账号锁 */
class LoginAttemptGuardTest {

    private LoginAttemptGuard guard;

    @BeforeEach
    void setUp() {
        guard = new LoginAttemptGuard(600, 5, 8, 10, 15);
    }

    @Test
    void blocksIpAfterThreshold() {
        for (int i = 0; i < 4; i++) {
            guard.recordFailure("9.9.9.9", "user" + i);
            assertEquals(0, guard.blockedSeconds("9.9.9.9"));
        }
        guard.recordFailure("9.9.9.9", "user5");
        assertTrue(guard.blockedSeconds("9.9.9.9") > 0);
    }

    @Test
    void secondOffenceEscalates() {
        for (int i = 0; i < 5; i++) guard.recordFailure("8.8.8.8", "u" + i);
        long first = guard.blockedSeconds("8.8.8.8");
        assertTrue(first > 3000 && first <= 3600);

        guard.unblock("8.8.8.8");
        // 解封会清零失败计数，但累计封禁次数保留：下一次再犯属于“再犯”
        for (int i = 0; i < 5; i++) guard.recordFailure("8.8.8.8", "u" + i);
        long second = guard.blockedSeconds("8.8.8.8");
        assertTrue(second > 5 * 3600);
    }

    @Test
    void credentialStuffingTriggersEarlier() {
        for (int i = 0; i < 8; i++) {
            guard.recordFailure("7.7.7.7", "name" + i);
        }
        assertTrue(guard.blockedSeconds("7.7.7.7") > 0);
    }

    @Test
    void accountLockedAcrossIps() {
        for (int i = 0; i < 9; i++) guard.recordFailure("10.0.0." + (i % 5), "victim");
        assertEquals(0, guard.accountLockedSeconds("victim"));
        guard.recordFailure("10.0.0.9", "victim");
        assertTrue(guard.accountLockedSeconds("victim") > 0);
    }

    @Test
    void successClearsCounters() {
        for (int i = 0; i < 3; i++) guard.recordFailure("6.6.6.6", "ok");
        guard.recordSuccess("6.6.6.6", "ok");
        assertEquals(0, guard.blockedSeconds("6.6.6.6"));
        for (int i = 0; i < 2; i++) guard.recordFailure("6.6.6.6", "ok");
        assertEquals(0, guard.blockedSeconds("6.6.6.6"));
    }

    @Test
    void blockedIpDoesNotBlockOtherIps() {
        for (int i = 0; i < 5; i++) guard.recordFailure("5.5.5.5", "x" + i);
        assertTrue(guard.blockedSeconds("5.5.5.5") > 0);
        assertEquals(0, guard.blockedSeconds("4.4.4.4"));
        assertFalse(guard.blockedSeconds("4.4.4.4") > 0);
    }
}
