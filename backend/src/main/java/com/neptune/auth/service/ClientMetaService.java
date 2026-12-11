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

    private volatile Map<String, String> cache = Map.of();
    private volatile long cacheAt = 0L;

    public ClientMetaService(SystemSettingMapper settingMapper,
                            ClientReleaseService releaseService,
                            @Value("${neptune.auth.client-heartbeat-interval-ms:30000}")
                            long defaultHeartbeatMs) {
        this.settingMapper = settingMapper;
        this.releaseService = releaseService;
        this.defaultHeartbeatMs = defaultHeartbeatMs;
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
    public long heartbeatIntervalMs() {
        String raw = settings().get("client.heartbeat_interval_ms");
        long value = defaultHeartbeatMs;
        if (raw != null && !raw.isBlank()) {
            try {
                value = Long.parseLong(raw.trim());
            } catch (NumberFormatException ignored) {
                // 配置写错就用默认值
            }
        }
        return Math.max(1_000L, Math.min(300_000L, value));
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    private Map<String, String> settings() {
        long now = System.currentTimeMillis();
        if (now - cacheAt < CACHE_MILLIS && !cache.isEmpty()) {
            return cache;
        }
        Map<String, String> fresh = new HashMap<>();
        try {
            List<SystemSetting> rows = settingMapper.selectList(new LambdaQueryWrapper<SystemSetting>()
                    .likeRight(SystemSetting::getKeyName, KEY_PREFIX));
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
