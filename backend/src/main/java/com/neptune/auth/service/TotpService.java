package com.neptune.auth.service;

import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TOTP（RFC 6238，微软 Authenticator 可扫）核心算法。
 *
 * <p>HMAC-SHA1、6 位、30 秒周期、允许 ±1 个周期；secret 20 字节随机。
 * secret 的加密/解密用 AES-256-GCM。密钥来自配置
 * {@code neptune.security.totp-encryption-key}（Base64 的 32 字节，生产配置，不进仓库）。</p>
 */
@Service
public class TotpService {

    private static final int STEP_SECONDS = 30;
    private static final int CODE_DIGITS = 6;
    private static final int SECRET_BYTES = 20;
    private static final int SKEW_STEPS = 1;
    /** RFC 4648 Base32 字母表（不含 0/1/I/O 的常见映射，这里用标准表） */
    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final SecureRandom random = new SecureRandom();
    private final byte[] encryptionKey;

    public TotpService(
            @org.springframework.beans.factory.annotation.Value("${neptune.security.totp-encryption-key:}")
            String keyBase64) {
        byte[] key;
        if (keyBase64 == null || keyBase64.isBlank()) {
            // 未配置时生成临时密钥：重启后旧 secret 解不开，仅保证启动不失败
            key = new byte[32];
            random.nextBytes(key);
        } else {
            key = Base64.getDecoder().decode(keyBase64.trim());
            if (key.length != 32) {
                throw new IllegalStateException("totp-encryption-key 必须是 Base64 的 32 字节（AES-256）");
            }
        }
        this.encryptionKey = key;
    }

    /** 生成新的 TOTP secret（Base32 字符串） */
    public String newSecret() {
        byte[] raw = new byte[SECRET_BYTES];
        random.nextBytes(raw);
        return base32Encode(raw);
    }

    /** otpauth:// URI，前端据此本地生成二维码 */
    public String otpauthUri(String issuer, String accountName, String secretBase32) {
        String label = urlEncode(issuer) + ":" + urlEncode(accountName);
        return "otpauth://totp/" + label
                + "?secret=" + secretBase32
                + "&issuer=" + urlEncode(issuer)
                + "&algorithm=SHA1&digits=" + CODE_DIGITS + "&period=" + STEP_SECONDS;
    }

    /**
     * 校验用户输入的 6 位码；允许 ±1 个周期。
     * 返回匹配到的 step（用于防重放），不匹配返回 -1。
     */
    public long verifyStep(String secretBase32, String code, long nowMs) {
        if (secretBase32 == null || code == null) return -1;
        String normalized = code.replaceAll("\\D", "");
        if (normalized.length() != CODE_DIGITS) return -1;
        long step = nowMs / 1000L / STEP_SECONDS;
        for (int i = -SKEW_STEPS; i <= SKEW_STEPS; i++) {
            String expect = codeForStep(secretBase32, step + i);
            if (expect != null && expect.equals(normalized)) return step + i;
        }
        return -1;
    }

    /** 指定 step 的 TOTP 码 */
    public String codeForStep(String secretBase32, long step) {
        byte[] key = base32Decode(secretBase32);
        if (key == null) return null;
        try {
            byte[] data = new byte[8];
            long t = step;
            for (int i = 7; i >= 0; i--) {
                data[i] = (byte) (t & 0xff);
                t >>= 8;
            }
            byte[] hash = hmacSha1(key, data);
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** 生成 10 个一次性恢复码（明文，入库前由调用方做 SHA-256） */
    public String[] newRecoveryCodes(int count) {
        String[] out = new String[count];
        for (int i = 0; i < count; i++) {
            byte[] raw = new byte[5];
            random.nextBytes(raw);
            out[i] = hex(raw).substring(0, 10);
        }
        return out;
    }

    /** AES-256-GCM 加密 secret，返回 Base64(iv || ciphertext) */
    public String encryptSecret(String secretBase32) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey(), new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(secretBase32.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TOTP secret 加密失败", e);
        }
    }

    /** 解密 secret */
    public String decryptSecret(String encrypted) {
        try {
            byte[] all = Base64.getDecoder().decode(encrypted);
            byte[] iv = new byte[12];
            byte[] ct = new byte[all.length - 12];
            System.arraycopy(all, 0, iv, 0, 12);
            System.arraycopy(all, 12, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, aesKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("TOTP secret 解密失败", e);
        }
    }

    public long nowMs() {
        return Instant.now().toEpochMilli();
    }

    private SecretKey aesKey() {
        return new SecretKeySpec(encryptionKey, "AES");
    }

    private static byte[] hmacSha1(byte[] key, byte[] data) throws GeneralSecurityException {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(key, "HmacSHA1"));
        return mac.doFinal(data);
    }

    static String base32Encode(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                bitsLeft -= 5;
                sb.append(B32.charAt((buffer >> bitsLeft) & 31));
            }
        }
        if (bitsLeft > 0) {
            sb.append(B32.charAt((buffer << (5 - bitsLeft)) & 31));
        }
        return sb.toString();
    }

    static byte[] base32Decode(String s) {
        if (s == null) return null;
        String clean = s.trim().replace("=", "").replace(" ", "").toUpperCase();
        if (clean.isEmpty()) return null;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0, bitsLeft = 0;
        for (int i = 0; i < clean.length(); i++) {
            int v = B32.indexOf(clean.charAt(i));
            if (v < 0) return null;
            buffer = (buffer << 5) | v;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                bitsLeft -= 8;
                out.write((buffer >> bitsLeft) & 0xff);
            }
        }
        return out.toByteArray();
    }

    private static String hex(byte[] raw) {
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String urlEncode(String s) {
        return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    /** 生成一个 32 字节 Base64 密钥（部署时用） */
    public static void main(String[] args) throws Exception {
        KeyGenerator kg = KeyGenerator.getInstance("AES");
        kg.init(256);
        SecretKey k = kg.generateKey();
        System.out.println(Base64.getEncoder().encodeToString(k.getEncoded()));
    }
}
