package com.neptune.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败计数与 IP 封禁（初版：进程内滑动窗口）。
 *
 * <p>与设计稿的 Redis Lua 版接口保持一致，二期把本类换成 Redis 实现，
 * 调用方无需改动。当前为单实例内存实现，重启清零、多实例不共享。</p>
 *
 * <p>规则（默认值，可在配置调整）：</p>
 * <ul>
 *   <li>单 IP 10 分钟密码错误 ≥ 5 次 → 封 1 小时；24h 内再犯 6 小时；第三次 24 小时</li>
 *   <li>同一 IP 10 分钟对 ≥ 8 个不同用户名失败 → 封 1 小时（撞库特征）</li>
 *   <li>单账号 15 分钟失败 ≥ 10 次 → 账号锁 15 分钟（管理员 30 分钟）</li>
 * </ul>
 */
@Component
public class LoginAttemptGuard {

    private final int windowSeconds;
    private final int ipFailThreshold;
    private final int credentialStuffingUsers;
    private final int accountFailThreshold;
    private final int accountLockMinutes;

    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();
    private final Map<String, Long> blockedUntil = new ConcurrentHashMap<>();
    private final Map<String, Integer> blockCount = new ConcurrentHashMap<>();
    private final Map<String, Long> lastBlockAt = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> accountFailures = new ConcurrentHashMap<>();
    private final Map<String, Long> accountLockedUntil = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Long>> ipUsernames = new ConcurrentHashMap<>();

    public LoginAttemptGuard(
            @Value("${neptune.security.login.fail-window-seconds:600}") int windowSeconds,
            @Value("${neptune.security.login.ip-fail-threshold:5}") int ipFailThreshold,
            @Value("${neptune.security.login.stuffing-users:8}") int credentialStuffingUsers,
            @Value("${neptune.security.login.account-fail-threshold:10}") int accountFailThreshold,
            @Value("${neptune.security.login.account-lock-minutes:15}") int accountLockMinutes) {
        this.windowSeconds = Math.max(1, windowSeconds);
        this.ipFailThreshold = Math.max(1, ipFailThreshold);
        this.credentialStuffingUsers = Math.max(1, credentialStuffingUsers);
        this.accountFailThreshold = Math.max(1, accountFailThreshold);
        this.accountLockMinutes = Math.max(1, accountLockMinutes);
    }

    /** 该 IP 当前是否被封禁；返回剩余秒数，未封禁返回 0。 */
    public long blockedSeconds(String ip) {
        if (ip == null || ip.isBlank()) return 0;
        Long until = blockedUntil.get(ip);
        if (until == null) return 0;
        long left = (until - System.currentTimeMillis()) / 1000;
        if (left <= 0) {
            blockedUntil.remove(ip);
            return 0;
        }
        return left;
    }

    /** 该账号当前是否被锁；返回剩余秒数，未锁定返回 0。 */
    public long accountLockedSeconds(String accountKey) {
        if (accountKey == null) return 0;
        Long until = accountLockedUntil.get(accountKey);
        if (until == null) return 0;
        long left = (until - System.currentTimeMillis()) / 1000;
        if (left <= 0) {
            accountLockedUntil.remove(accountKey);
            return 0;
        }
        return left;
    }

    /** 记录一次登录失败；IP 侧可能触发封禁，返回该 IP 当前剩余封禁秒数。 */
    public long recordFailure(String ip, String username) {
        if (ip == null || ip.isBlank()) return 0;
        long now = System.currentTimeMillis();

        Deque<Long> q = failures.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(now);
            while (!q.isEmpty() && q.peekFirst() < now - windowSeconds * 1000L) q.pollFirst();
        }

        // 撞库：同一 IP 在窗口内尝试了多少个不同用户名
        Map<String, Long> names = ipUsernames.computeIfAbsent(ip, k -> new ConcurrentHashMap<>());
        names.put(username == null ? "" : username.trim().toLowerCase(), now);
        names.entrySet().removeIf(e -> e.getValue() < now - windowSeconds * 1000L);

        boolean hitCount = q.size() >= ipFailThreshold;
        boolean hitStuff = names.size() >= credentialStuffingUsers;
        if (hitCount || hitStuff) {
            block(ip);
        }

        if (username != null && !username.isBlank()) {
            String key = username.trim().toLowerCase();
            Deque<Long> aq = accountFailures.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (aq) {
                aq.addLast(now);
                while (!aq.isEmpty() && aq.peekFirst() < now - accountFailThreshold * 60_000L) aq.pollFirst();
                if (aq.size() >= accountFailThreshold) {
                    accountLockedUntil.put(key, now + accountLockMinutes * 60_000L);
                    aq.clear();
                }
            }
        }
        return blockedSeconds(ip);
    }

    /** 密码校验通过：清掉该 IP / 账号的失败计数。 */
    public void recordSuccess(String ip, String username) {
        if (ip != null && !ip.isBlank()) {
            failures.remove(ip);
            ipUsernames.remove(ip);
        }
        if (username != null && !username.isBlank()) {
            accountFailures.remove(username.trim().toLowerCase());
        }
    }

    /** 手动解封（管理端调用）。 */
    public void unblock(String ip) {
        if (ip == null) return;
        blockedUntil.remove(ip);
        // 保留 blockCount/lastBlockAt：24h 内再犯要按"再犯"升级
        failures.remove(ip);
        ipUsernames.remove(ip);
    }

    private void block(String ip) {
        long now = System.currentTimeMillis();
        Long last = lastBlockAt.get(ip);
        boolean within24h = last != null && now - last < 24 * 3600_000L;
        int n = within24h ? blockCount.getOrDefault(ip, 0) + 1 : 1;
        blockCount.put(ip, n);
        lastBlockAt.put(ip, now);
        long hours = n == 1 ? 1 : n == 2 ? 6 : 24;
        blockedUntil.put(ip, now + hours * 3600_000L);
    }

    /** 清空全部状态（测试用） */
    public void reset() {
        failures.clear();
        blockedUntil.clear();
        blockCount.clear();
        lastBlockAt.clear();
        accountFailures.clear();
        accountLockedUntil.clear();
        ipUsernames.clear();
    }
}
