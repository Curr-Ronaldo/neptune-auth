package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.springframework.stereotype.Service;

/** Live system settings shared by trial enrollment and the successful-login guard. */
@Service
public class ClientAccessSettings {
    private final SystemSettingMapper mapper;
    public ClientAccessSettings(SystemSettingMapper mapper) { this.mapper = mapper; }

    public boolean trialEnabled() { return flag("auth_trial_enabled"); }
    public boolean clientHashEnforce() { return flag("security_client_hash_enforce"); }
    public int trialMinutes() { return number("auth_trial_minutes", 30, 1, 1440); }
    public boolean guardEnabled() { return flag("auth_login_guard_enabled"); }
    public int maxPerHour() { return number("auth_login_guard_max_per_hour", 10, 1, 10000); }

    private String value(String key) {
        SystemSetting s = mapper.selectOne(new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKeyName, key));
        return s == null ? null : s.getKeyValue();
    }
    private boolean flag(String key) {
        String raw = value(key);
        return "true".equalsIgnoreCase(raw) || "1".equals(raw);
    }
    private int number(String key, int fallback, int min, int max) {
        try {
            int n = Integer.parseInt(value(key));
            return n >= min && n <= max ? n : fallback;
        } catch (NumberFormatException e) { return fallback; }
    }
    public static void validate(String key, Object value) {
        String raw = value == null ? "" : String.valueOf(value).trim();
        if ("auth_trial_enabled".equals(key) || "auth_login_guard_enabled".equals(key)) {
            if (!raw.matches("(?i:true|false|0|1)")) throw new BusinessException(key + " 必须为 true/false 或 0/1");
        }
        if ("auth_trial_minutes".equals(key) || "auth_login_guard_max_per_hour".equals(key)) {
            int max = "auth_trial_minutes".equals(key) ? 1440 : 10000;
            try {
                int n = Integer.parseInt(raw);
                if (n < 1 || n > max) throw new NumberFormatException();
            } catch (NumberFormatException e) { throw new BusinessException(key + " 必须为 1-" + max + " 的整数"); }
        }
    }
}
