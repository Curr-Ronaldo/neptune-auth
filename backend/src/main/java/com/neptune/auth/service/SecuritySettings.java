package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账号安全配置（存在 system_setting 表，管理端「账号安全」tab 可调）。
 *
 * <p>配置键：</p>
 * <ul>
 *   <li>{@code security_agent_2fa_required} — 是否强制所有代理开启二次验证</li>
 *   <li>{@code security_agent_login_max_fail} — 单账号登录失败阈值（窗口内）</li>
 *   <li>{@code security_agent_login_window_seconds} — 失败统计窗口秒数</li>
 *   <li>{@code security_agent_login_lock_minutes} — 达到阈值后锁定时长（分钟）</li>
 *   <li>{@code security_admin_2fa_required} — 是否强制超管开启二次验证</li>
 * </ul>
 *
 * <p>带 5 秒缓存，避免每次登录都查库；保存设置后调用 {@link #invalidate()} 立即生效。</p>
 */
@Service
public class SecuritySettings {

    public static final String KEY_AGENT_2FA_REQUIRED = "security_agent_2fa_required";
    public static final String KEY_AGENT_MAX_FAIL = "security_agent_login_max_fail";
    public static final String KEY_AGENT_WINDOW = "security_agent_login_window_seconds";
    public static final String KEY_AGENT_LOCK_MINUTES = "security_agent_login_lock_minutes";
    public static final String KEY_ADMIN_2FA_REQUIRED = "security_admin_2fa_required";
    public static final String KEY_ADMIN_MAX_FAIL = "security_admin_login_max_fail";
    public static final String KEY_ADMIN_WINDOW = "security_admin_login_window_seconds";
    public static final String KEY_ADMIN_LOCK_MINUTES = "security_admin_login_lock_minutes";

    /** 管理员默认锁定时长（分钟） */
    public static final int DEFAULT_ADMIN_LOCK_MINUTES = 30;

    private static final long CACHE_MS = 5_000L;

    private final SystemSettingMapper settingMapper;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private volatile long cacheAt = 0;

    public SecuritySettings(SystemSettingMapper settingMapper) {
        this.settingMapper = settingMapper;
    }

    public void invalidate() {
        cache.clear();
        cacheAt = 0;
    }

    private String raw(String key) {
        long now = System.currentTimeMillis();
        if (now - cacheAt > CACHE_MS) {
            cache.clear();
            for (SystemSetting s : settingMapper.selectList(new LambdaQueryWrapper<>())) {
                cache.put(s.getKeyName(), s.getKeyValue());
            }
            cacheAt = now;
        }
        return cache.get(key);
    }

    private boolean bool(String key) {
        String v = raw(key);
        return "1".equals(v) || "true".equalsIgnoreCase(v == null ? "" : v);
    }

    private int intOf(String key, int def) {
        String v = raw(key);
        if (v == null || v.isBlank()) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** 强制代理二次验证 */
    public boolean agent2faRequired() {
        return bool(KEY_AGENT_2FA_REQUIRED);
    }

    /** 强制超管二次验证 */
    public boolean admin2faRequired() {
        return bool(KEY_ADMIN_2FA_REQUIRED);
    }

    /** 单账号失败阈值 */
    public int agentMaxFail() {
        return Math.max(1, intOf(KEY_AGENT_MAX_FAIL, AgentLoginLockService.DEFAULT_THRESHOLD));
    }

    /** 失败统计窗口（秒） */
    public int agentWindowSeconds() {
        return Math.max(1, intOf(KEY_AGENT_WINDOW, AgentLoginLockService.DEFAULT_WINDOW_SECONDS));
    }

    /** 达到阈值后的锁定时长（分钟） */
    public int agentLockMinutes() {
        return Math.max(1, intOf(KEY_AGENT_LOCK_MINUTES, AgentLoginLockService.DEFAULT_LOCK_MINUTES));
    }

    /** 管理员单账号失败阈值 */
    public int adminMaxFail() {
        return Math.max(1, intOf(KEY_ADMIN_MAX_FAIL, AgentLoginLockService.DEFAULT_THRESHOLD));
    }

    /** 管理员失败统计窗口（秒） */
    public int adminWindowSeconds() {
        return Math.max(1, intOf(KEY_ADMIN_WINDOW, AgentLoginLockService.DEFAULT_WINDOW_SECONDS));
    }

    /** 管理员达到阈值后的锁定时长（分钟） */
    public int adminLockMinutes() {
        return Math.max(1, intOf(KEY_ADMIN_LOCK_MINUTES, DEFAULT_ADMIN_LOCK_MINUTES));
    }
}
