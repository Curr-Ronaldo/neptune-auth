package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端元信息：版本 / 更新策略 / 公告 / 心跳间隔。
 *
 * 数据都放 system_setting（k/v 表），键统一以 {@code client.} 开头。
 * 读库有 60 秒本地缓存 —— 改配置不用重启服务，也不会每个心跳都打一次库。
 */
@Service
public class ClientMetaService {

    private static final long CACHE_MILLIS = 60_000L;
    private static final String KEY_PREFIX = "client.";

    private final SystemSettingMapper settingMapper;
    private final ClientReleaseService releaseService;
    private final long defaultHeartbeatMs;
    private final long defaultSessionTtlSeconds;

    private volatile Map<String, String> cache = Map.of();
    private volatile long cacheAt = 0L;

    public ClientMetaService(SystemSettingMapper settingMapper,
                            ClientReleaseService releaseService,
                            @Value("${neptune.auth.client-heartbeat-interval-ms:30000}")
                            long defaultHeartbeatMs,
                            @Value("${neptune.auth.client-session-ttl-seconds:300}")
                            long defaultSessionTtlSeconds) {
        this.settingMapper = settingMapper;
        this.releaseService = releaseService;
        this.defaultHeartbeatMs = defaultHeartbeatMs;
        this.defaultSessionTtlSeconds = defaultSessionTtlSeconds;
    }

    /** GET /client/version */
    public Map<String, Object> version(String soft, String clientVersion) {
        Map<String, String> s = settings();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("soft", soft == null || soft.isBlank() ? "Neptune" : soft);
        m.put("latest", orDefault(s.get("client.latest_version"), "1.0.0"));
        m.put("force_update", "1".equals(s.get("client.force_update")));
        m.put("soft_stop", "1".equals(s.get("client.soft_stop")));
        m.put("download_url", orDefault(s.get("client.download_url"), ""));
        m.put("changelog", orDefault(s.get("client.changelog"), ""));
        m.put("heartbeat_interval_ms", heartbeatIntervalMs());
        m.put("server_time", LocalDateTime.now());

        // 版本发布表里有已发布版本时，以它为准（后台「版本发布」菜单维护）；
        // 没有则退回到 system_setting 的 client.* 配置，保持旧行为。
        try {
            var release = releaseService.current();
            if (release != null) {
                m.put("latest", release.getVersion());
                m.put("download_url", release.getDownloadUrl());
                m.put("changelog", release.getChangelog() == null ? "" : release.getChangelog());
                m.put("sha256", release.getSha256());
                m.put("file_size", release.getFileSize());
                m.put("file_name", release.getFileName());
                m.put("force_update", release.getForceUpdate() != null && release.getForceUpdate() == 1);
                m.put("min_version", release.getMinVersion());
                m.put("release_source", "release_table");
            } else {
                m.put("release_source", "system_setting");
            }
        } catch (Exception e) {
            m.put("release_source", "system_setting");
        }

        if (clientVersion != null && !clientVersion.isBlank()) {
            m.put("client_version", clientVersion);
            boolean outdated = false;
            try {
                outdated = ClientReleaseService.compareVersion(m.get("latest").toString(), clientVersion) > 0;
            } catch (Exception ignored) {
                // 版本号格式不对就当不落后
            }
            m.put("update_available", outdated);
        }
        return m;
    }

    /** GET /client/bulletin */
    public Map<String, Object> bulletin() {
        Map<String, String> s = settings();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("title", orDefault(s.get("client.bulletin_title"), ""));
        m.put("content", orDefault(s.get("client.bulletin_content"), ""));

        List<SystemSetting> rows = settingMapper.selectList(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKeyName, "client.bulletin_content"));
        m.put("update_time", rows.isEmpty() ? null : rows.get(0).getUpdateTime());
        return m;
    }

    /** 心跳间隔（毫秒），夹在 1s ~ 5min 之间，配置写错也不至于把客户端打死 */
    /** 面板「安全配置 → 心跳间隔」写入的键（单位：秒） */
    public static final String HEARTBEAT_SECONDS_KEY = "auth_heartbeat_interval";

    public long heartbeatIntervalMs() {
        Map<String, String> s = settings();
        long value = 0L;

        // 1) 面板「安全配置」的秒数优先（前端存的是 300 = 5 分钟这种）
        String seconds = s.get(HEARTBEAT_SECONDS_KEY);
        if (seconds != null && !seconds.isBlank()) {
            try {
                value = Long.parseLong(seconds.trim()) * 1000L;
            } catch (NumberFormatException ignored) {
                value = 0L;
            }
        }

        // 2) 兼容老的 client.heartbeat_interval_ms（毫秒）
        if (value <= 0L) {
            String raw = s.get("client.heartbeat_interval_ms");
            if (raw != null && !raw.isBlank()) {
                try {
                    value = Long.parseLong(raw.trim());
                } catch (NumberFormatException ignored) {
                    value = 0L;
                }
            }
        }

        if (value <= 0L) value = defaultHeartbeatMs;
        // 心跳最长 3 分钟：配合客户端的“最近心跳新鲜度”门禁，缩短离线/挂线程窗口。
        return Math.max(30_000L, Math.min(180_000L, value));
    }

    /** 面板「安全配置 → 会话时长」写入的键（单位：分钟） */
    public static final String SESSION_TTL_MINUTES_KEY = "auth_session_ttl";

    /**
     * session 有效期（秒）。面板填的是分钟；不足心跳间隔的两倍时自动抬高，
     * 否则「5 分钟心跳 + 5 分钟会话」会在下一次心跳前就被判会话过期。
     */
    public long sessionTtlSeconds() {
        long seconds = 0L;
        String minutes = settings().get(SESSION_TTL_MINUTES_KEY);
        if (minutes != null && !minutes.isBlank()) {
            try {
                seconds = Long.parseLong(minutes.trim()) * 60L;
            } catch (NumberFormatException ignored) {
                seconds = 0L;
            }
        }
        if (seconds <= 0L) seconds = defaultSessionTtlSeconds;

        final long minimum = heartbeatIntervalMs() / 1000L * 2L + 30L;
        if (seconds < minimum) seconds = minimum;
        // 令牌最长 10 分钟：短 TTL + 高频续期，封禁/踢人更快生效。
        return Math.max(60L, Math.min(600L, seconds));
    }

    /** 在线判定窗口：心跳间隔的 2 倍再加 30 秒（5 分钟心跳 → 11 分钟窗口） */
    public long onlineWindowSeconds() {
        return Math.max(90L, heartbeatIntervalMs() / 1000L * 2L + 30L);
    }

    /** 面板保存设置后调用：立刻丢掉缓存，下一个 /version 就用新值 */
    public void invalidateCache() {
        cache = Map.of();
        cacheAt = 0L;
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    private Map<String, String> settings() {
        long now = System.currentTimeMillis();
        if (now - cacheAt < CACHE_MILLIS && !cache.isEmpty()) {
            return cache;
        }
        Map<String, String> fresh = new HashMap<>();
        try {
            // 不能只取 client.* 前缀：面板「安全配置」的心跳/会话时长是 auth_* 键，
            // 只按前缀过滤会读不到，导致面板怎么改都不生效（曾踩过）。
            // 表很小（约 30 行），整表读进缓存更省心。
            List<SystemSetting> rows = settingMapper.selectList(
                    new LambdaQueryWrapper<SystemSetting>()
                            .and(w -> w.likeRight(SystemSetting::getKeyName, KEY_PREFIX)
                                    .or().in(SystemSetting::getKeyName,
                                            HEARTBEAT_SECONDS_KEY, SESSION_TTL_MINUTES_KEY)));
            for (SystemSetting r : rows) {
                fresh.put(r.getKeyName(), r.getKeyValue());
            }
        } catch (Exception ignored) {
            // 读不到就退化成空表，调用方各自有默认值
        }
        cache = fresh;
        cacheAt = now;
        return fresh;
    }

    private static String orDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }
}
