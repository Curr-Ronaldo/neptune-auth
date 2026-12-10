package com.neptune.auth.service;

import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.ApiCodes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 一次性挑战（challenge）：抓包重放的直接解法。
 *
 * 生命周期：issue → 客户端签名时带上 → 服务端 consume（命中即删除）
 * 单实例内存即可；多实例部署时换 Redis（同一 key 空间、TTL 一致）。
 */
@Service
public class ClientChallengeService {

    private record Entry(String challenge, String hwid, long expMillis) {
    }

    private static final int MAX_PER_WINDOW = 6;
    private static final long WINDOW_MILLIS = 60_000L;

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> issueLog = new ConcurrentHashMap<>();
    private final SecureRandom rnd = new SecureRandom();
    private final long ttlSeconds;
    private final String keyId;

    public ClientChallengeService(
            @Value("${neptune.auth.sign.nonce-ttl-seconds:60}") long ttlSeconds,
            @Value("${neptune.auth.sign.key-id:v1}") String keyId) {
        this.ttlSeconds = Math.max(10, ttlSeconds);
        this.keyId = keyId;
    }

    public Map<String, Object> issue(String hwid, String ip) {
        String h = hwid == null ? "" : hwid.trim();
        if (h.isEmpty()) {
            throw new ApiCodeException(ApiCodes.SIG_MISSING, "缺少 hwid", 400);
        }
        limitIssue(h);

        String nonceId = randomHex(16);
        String challenge = randomHex(32);
        long exp = Instant.now().getEpochSecond() + ttlSeconds;
        store.put(nonceId, new Entry(challenge, h, exp * 1000L));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("challenge", challenge);
        out.put("nonce_id", nonceId);
        out.put("exp", exp);
        out.put("key_id", keyId);
        return out;
    }

    /**
     * 消费：不存在 → nonce_unknown；过期 → nonce_unknown；hwid 不符 → device_mismatch；命中即删。
     *
     * 注意顺序：调用方必须在 HMAC 校验通过之后才调这个方法，
     * 否则攻击者用一个坏签名就能把正常用户的 challenge 耗掉。
     */
    public String consume(String nonceId, String hwid) {
        if (nonceId == null || nonceId.isBlank()) {
            throw new ApiCodeException(ApiCodes.NONCE_REQUIRED, "缺少 X-Np-Nonce", 401);
        }
        Entry entry = store.get(nonceId.trim());
        if (entry == null) {
            throw new ApiCodeException(ApiCodes.NONCE_UNKNOWN, "挑战不存在或已过期，请重新获取", 401);
        }
        if (System.currentTimeMillis() > entry.expMillis()) {
            store.remove(nonceId.trim());
            throw new ApiCodeException(ApiCodes.NONCE_UNKNOWN, "挑战已过期，请重新获取", 401);
        }
        String h = hwid == null ? "" : hwid.trim();
        if (!entry.hwid().isEmpty() && !entry.hwid().equalsIgnoreCase(h)) {
            throw new ApiCodeException(ApiCodes.DEVICE_MISMATCH, "挑战与设备不匹配", 403);
        }
        if (!store.remove(nonceId.trim(), entry)) {
            // 并发下被别人先消费
            throw new ApiCodeException(ApiCodes.NONCE_USED, "挑战已被使用", 401);
        }
        return entry.challenge();
    }

    /** 只查不算（客户端要拿 challenge 参与签名，但仍需服务端校验一致性时用） */
    public String peekChallenge(String nonceId) {
        Entry entry = store.get(nonceId == null ? "" : nonceId.trim());
        return entry == null ? null : entry.challenge();
    }

    @Scheduled(fixedDelay = 30_000L)
    public void sweep() {
        long now = System.currentTimeMillis();
        store.entrySet().removeIf(e -> now > e.getValue().expMillis());
        long windowStart = now - WINDOW_MILLIS;
        issueLog.entrySet().removeIf(e -> {
            Deque<Long> d = e.getValue();
            synchronized (d) {
                while (!d.isEmpty() && d.peekFirst() < windowStart) {
                    d.pollFirst();
                }
                return d.isEmpty();
            }
        });
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    private void limitIssue(String hwid) {
        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MILLIS;
        Deque<Long> d = issueLog.computeIfAbsent(hwid, k -> new ArrayDeque<>());
        synchronized (d) {
            while (!d.isEmpty() && d.peekFirst() < windowStart) {
                d.pollFirst();
            }
            if (d.size() >= MAX_PER_WINDOW) {
                throw new ApiCodeException(ApiCodes.NONCE_USED, "挑战申请过于频繁，请稍后再试", 429);
            }
            d.addLast(now);
        }
    }

    private String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        rnd.nextBytes(buf);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte b : buf) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
