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

    /** 默认只信任本机反向代理；额外代理 IP 可用 JVM 属性 neptune.auth.trusted-proxy-ips 配置（逗号分隔）。 */
    public static String ipv4(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        String peer = clientIpv4(remote);
        String configured = System.getProperty("neptune.auth.trusted-proxy-ips", "");
        if (!isTrustedProxy(remote, configured)) return peer;

        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null) {
            // 从代理最近的一跳向外找，不能让未经信任的上游伪造最左侧地址。
            String[] hops = xff.split(",", -1);
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = toIpv4(hops[i]);
                if (hop == null) return peer;
                if (!isTrustedProxy(hop, configured)) return clientIpv4(hop);
            }
            return null;
        }
        String real = clientIpv4(request.getHeader("X-Real-IP"));
        return real != null ? real : peer;
    }

    private static String clientIpv4(String raw) {
        String ip = toIpv4(raw);
        return isLoopback(ip) ? null : ip;
    }

    private static boolean isLoopback(String ip) {
        return ip != null && ip.startsWith("127.");
    }

    private static boolean isTrustedProxy(String raw, String configured) {
        String ip = toIpv4(raw);
        if (isLoopback(ip) || "::1".equals(raw)) return true;
        if (ip == null) return false;
        for (String entry : configured.split(",")) {
            if (ip.equals(toIpv4(entry))) return true;
        }
        return false;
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
