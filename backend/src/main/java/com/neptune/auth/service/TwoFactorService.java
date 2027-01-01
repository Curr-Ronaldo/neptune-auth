package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 二次认证（TOTP）业务编排 —— 落库版。
 *
 * <p>绑定关系存 {@code account_2fa}；challenge / 待绑定 secret 放进程内内存（5~10 分钟，重启即失效）。</p>
 *
 * <p>登录两步：密码通过后若已绑定 2FA → 返回 challenge（10 分钟、一次性、最多 5 次尝试）；
 * 校验 TOTP 或恢复码成功才签发正式 JWT。</p>
 */
@Service
public class TwoFactorService {

    private static final int CHALLENGE_TTL_SECONDS = 600;
    private static final int CHALLENGE_MAX_ATTEMPTS = 5;
    private static final int RECOVERY_CODE_COUNT = 10;
    private static final int SETUP_TTL_SECONDS = 600;

    private final TotpService totp;
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<String, SetupSession> setups = new ConcurrentHashMap<>();

    public TwoFactorService(TotpService totp, JdbcTemplate jdbc) {
        this.totp = totp;
        this.jdbc = jdbc;
    }

    // ══ 绑定关系（account_2fa）════════════════════════════════════

    /** 账号是否已开启 2FA */
    public boolean isEnabled(String accountType, long accountId) {
        try {
            Integer n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM account_2fa WHERE account_type=? AND account_id=? AND enabled=1",
                    Integer.class, accountType, accountId);
            return n != null && n > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private String secretEnc(String accountType, long accountId) {
        try {
            return jdbc.query(
                    "SELECT secret_enc FROM account_2fa WHERE account_type=? AND account_id=? AND enabled=1",
                    (rs, i) -> rs.getString(1), accountType, accountId).stream().findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private long lastUsedStep(String accountType, long accountId) {
        try {
            Long step = jdbc.query(
                    "SELECT last_used_step FROM account_2fa WHERE account_type=? AND account_id=?",
                    (rs, i) -> rs.getLong(1), accountType, accountId).stream().findFirst().orElse(-1L);
            return step == null ? -1L : step;
        } catch (Exception e) {
            return -1L;
        }
    }

    private List<String> recoveryHashes(String accountType, long accountId) {
        try {
            String raw = jdbc.query(
                    "SELECT recovery_codes FROM account_2fa WHERE account_type=? AND account_id=?",
                    (rs, i) -> rs.getString(1), accountType, accountId).stream().findFirst().orElse(null);
            if (raw == null || raw.isBlank()) return new ArrayList<>();
            List<String> out = new ArrayList<>();
            for (String line : raw.split("\\r?\\n")) if (!line.isBlank()) out.add(line.trim());
            return out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    // ══ 绑定流程 ══════════════════════════════════════════════════

    /**
     * 开始绑定：生成 secret（10 分钟有效）并返回 setup_token 与 otpauth URI。
     */
    public Map<String, Object> beginSetup(String accountType, long accountId, String username) {
        String secret = totp.newSecret();
        String uri = totp.otpauthUri("AuthPUBG", username, secret);
        String token = randomId(18);
        setups.put(token, new SetupSession(accountType, accountId, username, secret,
                System.currentTimeMillis() + SETUP_TTL_SECONDS * 1000L));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("setup_token", token);
        out.put("secret", secret);
        out.put("otpauth_uri", uri);
        out.put("expires_in", SETUP_TTL_SECONDS);
        return out;
    }

    /** setup_token 对应的账号（供查询） */
    public SetupSession setupSession(String token) {
        SetupSession s = setups.get(token);
        if (s == null) return null;
        if (s.expiresAt < System.currentTimeMillis()) {
            setups.remove(token);
            return null;
        }
        return s;
    }

    /**
     * 扫码后提交 6 位码：校验通过则落库并生成恢复码（只显示一次）。
     */
    public Map<String, Object> confirmSetup(String setupToken, String code) {
        SetupSession s = setupSession(setupToken);
        if (s == null) throw new BusinessException("绑定已超时，请重新开始", 400);
        long step = totp.verifyStep(s.secret, code, totp.nowMs());
        if (step < 0) throw new BusinessException("验证码不正确", 400);

        String[] codes = totp.newRecoveryCodes(RECOVERY_CODE_COUNT);
        List<String> hashed = new ArrayList<>();
        for (String c : codes) hashed.add(sha256Hex(c));
        String joined = String.join("\n", hashed);

        jdbc.update("INSERT INTO account_2fa (account_type, account_id, secret_enc, enabled, last_used_step, recovery_codes) " +
                        "VALUES (?,?,?,1,?,?) " +
                        "ON DUPLICATE KEY UPDATE secret_enc=VALUES(secret_enc), enabled=1, last_used_step=VALUES(last_used_step), recovery_codes=VALUES(recovery_codes)",
                s.accountType, s.accountId, totp.encryptSecret(s.secret), step, joined);
        setups.remove(setupToken);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("recovery_codes", codes);
        return out;
    }

    /** 关闭 2FA（需当前 TOTP 校验，由调用方先校验密码） */
    public boolean disable(String accountType, long accountId, String code) {
        String enc = secretEnc(accountType, accountId);
        if (enc == null) return false;
        long step = totp.verifyStep(totp.decryptSecret(enc), code, totp.nowMs());
        if (step < 0) return false;
        jdbc.update("DELETE FROM account_2fa WHERE account_type=? AND account_id=?", accountType, accountId);
        return true;
    }

    /** 管理员重置他人 2FA */
    public void reset(String accountType, long accountId) {
        jdbc.update("DELETE FROM account_2fa WHERE account_type=? AND account_id=?", accountType, accountId);
        setups.entrySet().removeIf(e -> e.getValue().accountId == accountId
                && e.getValue().accountType.equals(accountType));
    }

    // ══ 登录 challenge ════════════════════════════════════════════

    public String startChallenge(String accountType, long accountId, String username) {
        String cid = randomId(18);
        challenges.put(cid, new Challenge(accountType, accountId, username,
                System.currentTimeMillis() + CHALLENGE_TTL_SECONDS * 1000L));
        return cid;
    }

    /**
     * 校验 TOTP 或恢复码；成功返回 challenge 对应的身份，失败返回 null。
     * 失败累计到 challenge，超过 5 次作废 challenge。
     */
    public Challenge verifyChallenge(String challengeId, String code, String recoveryCode) {
        Challenge c = challenges.get(challengeId);
        if (c == null) return null;
        if (c.expiresAt < System.currentTimeMillis()) {
            challenges.remove(challengeId);
            return null;
        }
        String enc = secretEnc(c.accountType, c.accountId);
        if (enc == null) return null;

        boolean ok = false;
        if (recoveryCode != null && !recoveryCode.isBlank()) {
            List<String> hashes = recoveryHashes(c.accountType, c.accountId);
            String h = sha256Hex(recoveryCode.trim());
            if (hashes.remove(h)) {
                jdbc.update("UPDATE account_2fa SET recovery_codes=? WHERE account_type=? AND account_id=?",
                        String.join("\n", hashes), c.accountType, c.accountId);
                ok = true;
            }
        } else {
            long step = totp.verifyStep(totp.decryptSecret(enc), code, totp.nowMs());
            if (step >= 0 && step > lastUsedStep(c.accountType, c.accountId)) {
                jdbc.update("UPDATE account_2fa SET last_used_step=? WHERE account_type=? AND account_id=?",
                        step, c.accountType, c.accountId);
                ok = true;
            }
        }

        if (ok) {
            challenges.remove(challengeId);
            return c;
        }
        c.attempts++;
        if (c.attempts >= CHALLENGE_MAX_ATTEMPTS) challenges.remove(challengeId);
        return null;
    }

    /** 撤销一个 challenge（登录失败时） */
    public void cancelChallenge(String challengeId) {
        challenges.remove(challengeId);
    }

    // ══ 工具 ══════════════════════════════════════════════════════

    public static final class Challenge {
        public final String accountType;
        public final long accountId;
        public final String username;
        final long expiresAt;
        int attempts;

        Challenge(String accountType, long accountId, String username, long expiresAt) {
            this.accountType = accountType;
            this.accountId = accountId;
            this.username = username;
            this.expiresAt = expiresAt;
        }
    }

    public static final class SetupSession {
        public final String accountType;
        public final long accountId;
        public final String username;
        final String secret;
        final long expiresAt;

        SetupSession(String accountType, long accountId, String username, String secret, long expiresAt) {
            this.accountType = accountType;
            this.accountId = accountId;
            this.username = username;
            this.secret = secret;
            this.expiresAt = expiresAt;
        }
    }

    private String randomId(int bytes) {
        byte[] raw = new byte[bytes];
        random.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
