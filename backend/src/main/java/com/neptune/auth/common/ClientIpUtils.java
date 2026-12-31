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

        // 只信代理设置的 X-Real-IP（Nginx real_ip 还原后的客户端 IP），
        // 不再读 XFF 首值：直连源站伪造 XFF 的请求拿不到信任跳。
        String real = clientIpv4(request.getHeader("X-Real-IP"));
        return real != null ? real : peer;
    }

    /**
     * 把单个 IP 文本规范成计数/封禁键：IPv4 原样，IPv6 统一按 /64 聚合，
     * IPv6 字面量（含 IPv4-mapped）返回其 IPv6 形式，非法值返回 null。
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String ip = toIpv4(raw);
        if (ip != null) return ip;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        int pct = s.indexOf('%');
        if (pct > 0) s = s.substring(0, pct);
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1).trim();
        if (!s.contains(":")) return null;
        // 展开 :: 后取前 4 组作为 /64 前缀
        String[] parts = expandIpv6(s);
        if (parts == null || parts.length != 8) return null;
        return parts[0] + ":" + parts[1] + ":" + parts[2] + ":" + parts[3] + "::/64";
    }

    private static String[] expandIpv6(String s) {
        int dbl = s.indexOf("::");
        String[] left, right;
        if (dbl >= 0) {
            left = dbl == 0 ? new String[0] : s.substring(0, dbl).split(":", -1);
            right = dbl + 2 >= s.length() ? new String[0] : s.substring(dbl + 2).split(":", -1);
        } else {
            left = s.split(":", -1);
            right = new String[0];
        }
        int fill = 8 - left.length - right.length;
        if (fill < 0) return null;
        String[] out = new String[8];
        int i = 0;
        for (String p : left) out[i++] = p;
        for (int f = 0; f < fill; f++) out[i++] = "0";
        for (String p : right) out[i++] = p;
        for (int k = 0; k < 8; k++) {
            String p = out[k];
            if (p == null || p.isEmpty() || p.length() > 4) return null;
            for (int j = 0; j < p.length(); j++) {
                char c = p.charAt(j);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
                if (!hex) return null;
            }
            // 去掉前导零，保证同一地址不同写法归一化结果一致
            out[k] = Integer.toHexString(Integer.parseInt(p, 16));
        }
        return out;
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
