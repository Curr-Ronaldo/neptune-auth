package com.neptune.auth.common;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 客户端 IP 提取：只保留 IPv4。
 *
 * 管理端用户表格只展示 IPv4，IPv6 地址会明显拉宽表格；新写入的客户端 IP 也统一
 * 只取 IPv4，IPv6-only 请求返回 null。IPv4-mapped IPv6（::ffff:a.b.c.d）会还原成 IPv4。
 */
public final class ClientIpUtils {

    private ClientIpUtils() {
    }

    /** 从请求头/连接地址提取第一个 IPv4；没有 IPv4 返回 null。 */
    public static String ipv4(HttpServletRequest request) {
        String candidate = firstHeaderValue(request.getHeader("X-Forwarded-For"));
        if (candidate == null) candidate = trimToNull(request.getHeader("X-Real-IP"));
        if (candidate == null) candidate = trimToNull(request.getRemoteAddr());
        return toIpv4(candidate);
    }

    /** 把单个 IP 文本规范成 IPv4；IPv6、非法值返回 null。 */
    public static String toIpv4(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1).trim();
        }

        // IPv4-mapped IPv6，例如 ::ffff:27.190.254.65
        if (s.regionMatches(true, 0, "::ffff:", 0, 7)) {
            String tail = s.substring(7).trim();
            if (isIpv4Literal(tail)) return tail;
        }

        if (isIpv4Literal(s)) return s;

        // 兼容 IPv4:port（IPv6 含多个冒号，不会被这里误判）
        int colon = s.indexOf(':');
        if (colon > 0 && s.indexOf(':', colon + 1) < 0) {
            String head = s.substring(0, colon);
            if (isIpv4Literal(head)) return head;
        }
        return null;
    }

    private static String firstHeaderValue(String header) {
        if (header == null) return null;
        int comma = header.indexOf(',');
        String first = comma > 0 ? header.substring(0, comma) : header;
        return trimToNull(first);
    }

    private static String trimToNull(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean isIpv4Literal(String raw) {
        String[] parts = raw.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return false;
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) return false;
            }
            int value;
            try {
                value = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                return false;
            }
            if (value < 0 || value > 255) return false;
        }
        return true;
    }
}
