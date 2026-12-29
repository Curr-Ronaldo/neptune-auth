package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

/** Explicitly requested, signed single-datum lease for the configured game image. */
@Service
public class ProfileLeaseService {
    public static final String KEY_IMAGE_TIMESTAMP = "profile_lease_image_timestamp";
    public static final String KEY_IMAGE_SIZE = "profile_lease_image_size";
    public static final String KEY_U_WORLD = "profile_lease_u_world";

    private final ApiSignService signer;
    private final SystemSettingMapper settingMapper;

    public ProfileLeaseService(ApiSignService signer, SystemSettingMapper settingMapper) {
        this.signer = signer;
        this.settingMapper = settingMapper;
    }

    public static boolean isLeaseSetting(String key) {
        return KEY_IMAGE_TIMESTAMP.equals(key) || KEY_IMAGE_SIZE.equals(key) || KEY_U_WORLD.equals(key);
    }

    private static long parse(String value) {
        try {
            if (value == null || value.isBlank()) return -1;
            String text = value.trim();
            return text.startsWith("0x") || text.startsWith("0X")
                    ? Long.parseLong(text.substring(2), 16) : Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private String setting(String key) {
        SystemSetting s = settingMapper.selectOne(
                new LambdaQueryWrapper<SystemSetting>().eq(SystemSetting::getKeyName, key));
        return s == null ? null : s.getKeyValue();
    }

    public static void validateSetting(String key, Object value) {
        if (!isLeaseSetting(key)) return;
        String raw = value == null ? "" : String.valueOf(value).trim();
        long parsed = parse(raw);
        if (parsed <= 0 || parsed > 0xffffffffL) {
            throw new BusinessException(key + " 必须为 1-4294967295 的十进制或 0x 十六进制整数");
        }
    }

    public static void validateSettings(String imageTimestamp, String imageSize, String uWorld) {
        long ts = parse(imageTimestamp);
        long size = parse(imageSize);
        long world = parse(uWorld);
        if (ts <= 0 || ts > 0xffffffffL || size <= 0 || size > 0xffffffffL
                || world <= 0 || world > 0xffffffffL || world >= size) {
            throw new BusinessException("Profile 租约参数无效：需为 1-4294967295 的整数，且 UWorld 必须小于镜像大小");
        }
    }

    private Snapshot snapshot() {
        long imageTimestamp = parse(setting(KEY_IMAGE_TIMESTAMP));
        long imageSize = parse(setting(KEY_IMAGE_SIZE));
        long uWorld = parse(setting(KEY_U_WORLD));
        if (!signer.isResponseEnabled() || !"ed25519".equals(signer.getAlgorithm())
                || imageTimestamp <= 0 || imageTimestamp > 0xffffffffL
                || imageSize <= 0 || imageSize > 0xffffffffL
                || uWorld <= 0 || uWorld > 0xffffffffL || uWorld >= imageSize) {
            throw new BusinessException("profile lease configuration unavailable", 503);
        }
        return new Snapshot(imageTimestamp, imageSize, uWorld);
    }

    private record Snapshot(long imageTimestamp, long imageSize, long uWorld) {}

    public void requireAvailable() {
        snapshot();
    }

    public void issue(Map<String, Object> out, ClientSession session, LocalDateTime accountExpire) {
        Snapshot lease = snapshot();
        if (session == null || session.getSessionId() == null || session.getHwid() == null
                || session.getHwid().isBlank() || session.getExpireAt() == null || accountExpire == null) {
            throw new BusinessException("profile lease session unavailable", 503);
        }
        long expiry = Math.min(session.getExpireAt().atZone(ZoneId.systemDefault()).toEpochSecond(),
                accountExpire.atZone(ZoneId.systemDefault()).toEpochSecond());
        if (expiry <= System.currentTimeMillis() / 1000L) {
            throw new BusinessException("profile lease expired", 403);
        }
        String payload = "neptune-profile-v1|" + session.getSessionId() + "|"
                + ClientAuthService.normalizeHwid(session.getHwid()) + "|" + expiry + "|"
                + lease.imageTimestamp() + "|" + lease.imageSize() + "|" + lease.uWorld();
        String signature = signer.signToken(payload);
        if (signature == null) throw new BusinessException("profile lease signature unavailable", 503);
        out.put("profile_lease_value", lease.uWorld());
        out.put("profile_lease_expire_at", expiry);
        out.put("profile_lease_signature", signature);
    }
}
