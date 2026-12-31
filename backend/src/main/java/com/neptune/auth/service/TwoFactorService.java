package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 二次认证（TOTP）业务编排 —— 初版骨架。
 *
 * <p>登录两步：密码通过后若已绑定 2FA → 返回 challenge（5 分钟、一次性、最多 5 次尝试）；
 * 校验 TOTP 或恢复码成功才签发正式 JWT。</p>
 *
 * <p><b>本初版把绑定关系与 challenge 放进程内内存</b>，重启丢失；表结构
 * （{@code account_2fa}、{@code security_login_log}）已随迁移脚本落地，审核后把本类
 * 换成 Mapper 读写即可，接口不变。</p>
 */
@Service
public class TwoFactorService {

    private static final int CHALLENGE_TTL_SECONDS = 300;
    private static final int CHALLENGE_MAX_ATTEMPTS = 5;
    private static final int RECOVERY_CODE_COUNT = 10;

    private final TotpService totp;
    private final SecureRandom random = new SecureRandom();

    /** account_2fa 的内存替身：accountType:accountId → account */
    private final Map<String, Account2fa> accounts = new ConcurrentHashMap<>();
    /** challenge_id → challenge */
    private final Map<String, Challenge> challenges = new ConcurrentHashMap<>();
    /** setup_token → 待绑定的账号 */
    private final Map<String, SetupSession> setups = new ConcurrentHashMap<>();

    public TwoFactorService(TotpService totp) {
        this.totp = totp;
    }

    /** 账号是否已开启 2FA */
    public boolean isEnabled(String accountType, long accountId) {
        Account2fa a = accounts.get(key(accountType, accountId));
        return a != null && a.enabled;
    }

    /** 开始绑定：生成 secret（10 分钟有效）并返回 otpauth URI */
    public Map<String, Object> beginSetup(String accountType, long accountId, String username) {
        String secret = totp.newSecret();
        String uri = totp.otpauthUri("RankPUBG", username, secret);
        setups.put(accountType + ":" + accountId, new SetupSession(secret, System.currentTimeMillis() + 10 * 60_000L));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("secret", secret);
        out.put("otpauth_uri", uri);
        out.put("expires_in", 600);
        return out;
    }

    /** 扫码后提交 6 位码：校验通过则落库并生成恢复码（只显示一次） */
    public Map<String, Object> confirmSetup(String accountType, long accountId, String username, String code) {
        SetupSession s = setups.get(accountType + ":" + accountId);
        if (s == null || s.expiresAt < System.currentTimeMillis()) {
            setups.remove(accountType + ":" + accountId);
            throw new BusinessException("绑定已超时，请重新开始", 400);
        }
        long step = totp.verifyStep(s.secret, code, totp.nowMs());
        if (step < 0) {
            throw new BusinessException("验证码不正确", 400);
        }
        String[] codes = totp.newRecoveryCodes(RECOVERY_CODE_COUNT);
        List<String> hashed = new ArrayList<>();
        for (String c : codes) hashed.add(sha256Hex(c));
        Account2fa acc = new Account2fa();
        acc.secretEnc = totp.encryptSecret(s.secret);
        acc.enabled = true;
        acc.lastUsedStep = step;
        acc.recoveryHashes = hashed;
        accounts.put(key(accountType, accountId), acc);
        setups.remove(accountType + ":" + accountId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("recovery_codes", codes);
        return out;
    }

    /** 已绑定账号发起 challenge */
    public String startChallenge(String accountType, long accountId) {
        String cid = randomId(18);
        challenges.put(cid, new Challenge(accountType, accountId, System.currentTimeMillis() + CHALLENGE_TTL_SECONDS * 1000L));
        return cid;
    }

    /**
     * 校验 TOTP 或恢复码；成功返回 true。
     * 失败累计到 challenge，超过 5 次作废 challenge。
     */
    public boolean verifyChallenge(String challengeId, String code, String recoveryCode) {
        Challenge c = challenges.get(challengeId);
        if (c == null || c.expiresAt < System.currentTimeMillis()) {
            challenges.remove(challengeId);
            return false;
        }
        Account2fa acc = accounts.get(key(c.accountType, c.accountId));
        if (acc == null || !acc.enabled) return false;

        if (recoveryCode != null && !recoveryCode.isBlank()) {
            String h = sha256Hex(recoveryCode.trim());
            if (acc.recoveryHashes.remove(h)) {
                challenges.remove(challengeId);
                return true;
            }
        } else {
            long step = totp.verifyStep(totp.decryptSecret(acc.secretEnc), code, totp.nowMs());
            if (step >= 0 && step > acc.lastUsedStep) {
                acc.lastUsedStep = step; // 防重放
                challenges.remove(challengeId);
                return true;
            }
        }

        c.attempts++;
        if (c.attempts >= CHALLENGE_MAX_ATTEMPTS) challenges.remove(challengeId);
        return false;
    }

    /** 管理员重置他人 2FA（审计由调用方写） */
    public void reset(String accountType, long accountId) {
        accounts.remove(key(accountType, accountId));
        setups.remove(accountType + ":" + accountId);
    }

    /** 撤销一个 challenge（登录失败时） */
    public void cancelChallenge(String challengeId) {
        challenges.remove(challengeId);
    }

    private static String key(String accountType, long accountId) {
        return accountType + ":" + accountId;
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

    private static final class Account2fa {
        String secretEnc;
        boolean enabled;
        long lastUsedStep = -1;
        List<String> recoveryHashes = new ArrayList<>();
    }

    private static final class Challenge {
        final String accountType;
        final long accountId;
        final long expiresAt;
        int attempts;

        Challenge(String accountType, long accountId, long expiresAt) {
            this.accountType = accountType;
            this.accountId = accountId;
            this.expiresAt = expiresAt;
        }
    }

    private static final class SetupSession {
        final String secret;
        final long expiresAt;

        SetupSession(String secret, long expiresAt) {
            this.secret = secret;
            this.expiresAt = expiresAt;
        }
    }
}
