package com.neptune.auth.config;

import com.neptune.auth.common.ClientIpUtils;
import com.neptune.auth.service.LoginAttemptGuard;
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
 * 安全守卫过滤器（初版）：在任何业务之前做 IP 封禁检查与按 IP 限流。
 *
 * <p>封禁中的 IP 直接 429，不进入后面的 BCrypt 校验（省 CPU、抗 CC）。
 * 返回 429 + Retry-After + JSON。限流计数初版使用进程内内存（单实例）；
 * 多实例部署时换成 Redis Lua。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class SecurityGuardFilter extends OncePerRequestFilter {

    /** 跳过静态资源与健康检查 */
    private static boolean skipped(String path) {
        return path.startsWith("/actuator")
                || path.startsWith("/assets")
                || path.startsWith("/health")
                || path.equals("/favicon.ico");
    }

    private final LoginAttemptGuard guard;
    private final int apiPerMinute;
    private final int loginPerMinute;

    public SecurityGuardFilter(LoginAttemptGuard guard,
                               @org.springframework.beans.factory.annotation.Value(
                                       "${neptune.security.cc.api-per-minute:300}") int apiPerMinute,
                               @org.springframework.beans.factory.annotation.Value(
                                       "${neptune.security.cc.login-per-minute:20}") int loginPerMinute) {
        this.guard = guard;
        this.apiPerMinute = Math.max(1, apiPerMinute);
        this.loginPerMinute = Math.max(1, loginPerMinute);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || skipped(path)) {
            chain.doFilter(request, response);
            return;
        }
        String ip = ClientIpUtils.normalize(ClientIpUtils.ipv4(request));

        long blocked = guard.blockedSeconds(ip);
        if (blocked > 0) {
            tooMany(response, blocked, "访问被临时封禁，请稍后再试");
            return;
        }

        // 登录类接口的在登录失败计数里也会触发封禁；这里只做兜底并发限流
        boolean loginPath = path.endsWith("/login") || path.contains("/login/");
        int limit = loginPath ? loginPerMinute : apiPerMinute;
        if (rateLimitExceeded(ip, path, limit)) {
            tooMany(response, 60, "请求过于频繁，请稍后再试");
            return;
        }

        chain.doFilter(request, response);
    }

    private final java.util.Map<String, java.util.Deque<Long>> window =
            new java.util.concurrent.ConcurrentHashMap<>();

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

    private static void tooMany(HttpServletResponse response, long retryAfterSeconds, String message)
            throws IOException {
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(
                "{\"error\":\"" + message + "\",\"retry_after\":" + retryAfterSeconds + "}");
    }
}
