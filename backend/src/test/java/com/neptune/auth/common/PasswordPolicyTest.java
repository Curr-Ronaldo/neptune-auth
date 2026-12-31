package com.neptune.auth.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 密码强度策略 */
class PasswordPolicyTest {

    @Test
    void strongPasswordPasses() {
        assertNull(PasswordPolicy.validate("Zq7!mP2#vK9&xR", "admin"));
    }

    @Test
    void tooShortFails() {
        String msg = PasswordPolicy.validate("Ab1!def", "admin");
        assertNotNull(msg);
        assertTrue(msg.contains("12"));
    }

    @Test
    void missingClassReported() {
        assertTrue(PasswordPolicy.validate("abcdefgh12345!", "admin").contains("大写"));
        assertTrue(PasswordPolicy.validate("ABCDEFGH12345!", "admin").contains("小写"));
        assertTrue(PasswordPolicy.validate("Abcdefghaaaaaa!", "admin").contains("数字"));
        assertTrue(PasswordPolicy.validate("Abcdefgh123456", "admin").contains("符号"));
    }

    @Test
    void weakWordRejected() {
        assertNotNull(PasswordPolicy.validate("Qx9!admin12345", "someone"));
        assertNotNull(PasswordPolicy.validate("Qx9!password123", "someone"));
        assertNotNull(PasswordPolicy.validate("Qx9!123456789", "someone"));
    }

    @Test
    void containsUsernameRejected() {
        assertNotNull(PasswordPolicy.validate("xXwcs927Zz!9", "wcs927"));
    }

    @Test
    void sequentialOrRepeatedRejected() {
        assertNotNull(PasswordPolicy.validate("Abcd!23456789", "u"));
        assertNotNull(PasswordPolicy.validate("Aaaaa!1234567", "u"));
    }

    @Test
    void customerKeepsOldRule() {
        assertNull(PasswordPolicy.validateCustomer("123456"));
        assertNotNull(PasswordPolicy.validateCustomer("12345"));
        assertFalse(PasswordPolicy.MIN_LENGTH_CUSTOMER > 6);
        assertEquals(12, PasswordPolicy.MIN_LENGTH);
    }
}
