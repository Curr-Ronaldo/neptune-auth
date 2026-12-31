package com.neptune.auth.common;

/**
 * 密码强度策略。
 *
 * <p>管理员/代理这类能接触资金与卡密的账号：最小 12 位，且必须同时包含大写、小写、
 * 数字、符号；禁止常见弱口令、连续/重复字符、与用户名相同或包含用户名。</p>
 *
 * <p>客户端玩家账号沿用原有规则（仅最小长度），由调用方通过 {@link #validateCustomer}
 * 或直接跳过校验。</p>
 */
public final class PasswordPolicy {

    /** 强密码最小长度 */
    public static final int MIN_LENGTH = 12;
    /** 客户端玩家账号沿用旧规则 */
    public static final int MIN_LENGTH_CUSTOMER = 6;

    private static final String[] WEAK_BASE = {
            "password", "passw0rd", "123456", "12345678", "123456789", "1234567890",
            "qwerty", "qwertyuiop", "abc123", "111111", "admin", "admin123", "root",
            "letmein", "iloveyou", "welcome", "monkey", "dragon", "sunshine",
            "neptune", "rankpubg", "qazwsx", "1qaz2wsx", "zxcvbnm", "asdfghjkl",
    };

    private PasswordPolicy() {
    }

    /**
     * 校验管理员/代理密码；通过返回 null，不通过返回给用户看的原因。
     */
    public static String validate(String password, String username) {
        if (password == null || password.isEmpty()) {
            return "密码不能为空";
        }
        if (password.length() < MIN_LENGTH) {
            return "密码至少 " + MIN_LENGTH + " 位";
        }
        if (password.length() > 128) {
            return "密码最长 128 位";
        }

        boolean upper = false, lower = false, digit = false, symbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c >= 'A' && c <= 'Z') upper = true;
            else if (c >= 'a' && c <= 'z') lower = true;
            else if (c >= '0' && c <= '9') digit = true;
            else if (c > ' ' && c != 127) symbol = true;
        }
        StringBuilder missing = new StringBuilder();
        if (!upper) missing.append("大写字母");
        if (!lower) append(missing, "小写字母");
        if (!digit) append(missing, "数字");
        if (!symbol) append(missing, "符号");
        if (missing.length() > 0) {
            return "密码还需包含 " + missing;
        }

        if (isSequential(password) || isRepeated(password)) {
            return "密码不能是连续或重复的字符";
        }
        String lowered = password.toLowerCase();
        for (String weak : WEAK_BASE) {
            if (lowered.contains(weak)) {
                return "密码过于常见，请换一个";
            }
        }
        if (username != null && username.trim().length() >= 3) {
            String u = username.trim().toLowerCase();
            if (lowered.contains(u)) {
                return "密码不能包含用户名";
            }
        }
        return null;
    }

    /** 客户端玩家账号：沿用旧的最小长度规则 */
    public static String validateCustomer(String password) {
        if (password == null || password.length() < MIN_LENGTH_CUSTOMER) {
            return "密码至少 " + MIN_LENGTH_CUSTOMER + " 位";
        }
        return null;
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append('、');
        sb.append(part);
    }

    private static boolean isSequential(String s) {
        if (s.length() < 4) return false;
        int asc = 1, desc = 1;
        for (int i = 1; i < s.length(); i++) {
            int d = s.charAt(i) - s.charAt(i - 1);
            if (d == 1) asc++; else asc = 1;
            if (d == -1) desc++; else desc = 1;
            if (asc >= 4 || desc >= 4) return true;
        }
        return false;
    }

    private static boolean isRepeated(String s) {
        if (s.length() < 4) return false;
        int streak = 1;
        for (int i = 1; i < s.length(); i++) {
            if (s.charAt(i) == s.charAt(i - 1)) {
                streak++;
                if (streak >= 4) return true;
            } else {
                streak = 1;
            }
        }
        return false;
    }
}
