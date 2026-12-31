package com.neptune.auth.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 安全守卫过滤器（初版）：只保留 per-IP 限流；IP 封禁已按新决定移除
 * （改为登录失败达阈值后锁定账号，见 {@code AgentLoginLockService}）。
 *
 * <p>限流计数为进程内内存（单实例）；多实例部署时换成 Redis Lua。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SecurityGuardFilter extends OncePerRequestFilter {

    private static final int API_PER_MINUTE = 300;
    private static final int LOGIN_PER_MINUTE = 20;

    private final java.util.Map<String, java.util.Deque<Long>> window =
            new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || path.startsWith("/actuator")
                || path.startsWith("/assets") || path.startsWith("/health")
                || path.equals("/favicon.ico")) {
            chain.doFilter(request, response);
            return;
        }
        String ip = com.neptune.auth.common.ClientIpUtils.ipv4(request);
        boolean loginPath = path.endsWith("/login") || path.contains("/login/");
        int limit = loginPath ? LOGIN_PER_MINUTE : API_PER_MINUTE;
        if (rateLimitExceeded(ip, path, limit)) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(
                    "{\"error\":\"请求过于频繁，请稍后再试\",\"retry_after\":60}");
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean rateLimitExceeded(String ip, String path, int perMinute) {
        if (ip == null || ip.isBlank()) return false;
        String key = ip + "|" + path;
        long now = System.currentTimeMillis();
        java.util.Deque<Long> q = window.computeIfAbsent(key, k -> new java.util.ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < now - 60_000L) q.pollFirst();
            if (q.size() >= perMinute) return true;
            q.addLast(now);
            return false;
        }
    }
}
