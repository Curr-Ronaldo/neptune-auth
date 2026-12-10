package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端接口限流（进程内滑动窗口）。
 *
 * 只做一件事：登录/注册的失败尝试太快时返回 429，挡住最原始的密码爆破。
 * 注意：计数在内存里，多实例部署会各自计数 —— 单机部署够用，上多实例要换 Redis。
 */
@Component
public class ClientRateLimiter {

    /** 超过这个数量就该清理空桶了 */
    private static final int PURGE_THRESHOLD = 4096;

    private final int windowSeconds;
    private final int loginPerIp;
    private final int loginPerUser;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    public ClientRateLimiter(
            @Value("${neptune.auth.rate-limit.window-seconds:300}") int windowSeconds,
            @Value("${neptune.auth.rate-limit.login-per-ip:10}") int loginPerIp,
            @Value("${neptune.auth.rate-limit.login-per-user:8}") int loginPerUser) {
        this.windowSeconds = Math.max(1, windowSeconds);
        this.loginPerIp = Math.max(1, loginPerIp);
        this.loginPerUser = Math.max(1, loginPerUser);
    }

    /** 按 IP 记一次登录尝试 */
    public void hitLoginByIp(String ip) {
        hit("ip:" + (ip == null ? "" : ip), loginPerIp);
    }

    /** 按账号记一次登录尝试 */
    public void hitLoginByUser(String username) {
        hit("user:" + (username == null ? "" : username.trim().toLowerCase()), loginPerUser);
    }

    private void hit(String key, int max) {
        if (key.length() <= 3) {
            return;
        }
        long now = System.currentTimeMillis();
        long windowStart = now - windowSeconds * 1000L;

        Deque<Long> deque = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            while (!deque.isEmpty() && deque.peekFirst() < windowStart) {
                deque.pollFirst();
            }
            if (deque.size() >= max) {
                throw new BusinessException(
                        "尝试过于频繁，请 " + windowSeconds + " 秒后再试", 429);
            }
            deque.addLast(now);
        }

        if (hits.size() > PURGE_THRESHOLD) {
            purge(windowStart);
        }
    }

    private void purge(long windowStart) {
        Iterator<Map.Entry<String, Deque<Long>>> it = hits.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> d = it.next().getValue();
            boolean empty;
            synchronized (d) {
                while (!d.isEmpty() && d.peekFirst() < windowStart) {
                    d.pollFirst();
                }
                empty = d.isEmpty();
            }
            if (empty) {
                it.remove();
            }
        }
    }
}
