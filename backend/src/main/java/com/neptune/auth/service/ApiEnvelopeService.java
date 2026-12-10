package com.neptune.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.ApiCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 请求载荷加密层（第二层，第一层是 TLS + pin，第三层是 HMAC 签名）。
 *
 * 报文格式（客户端把原本的 JSON 明文替换成这个）：
 * <pre>
 *   { "iv": "&lt;base64 16B&gt;", "ct": "&lt;base64 密文&gt;", "tag": "&lt;base64 HMAC-SHA256 前 16B&gt;" }
 * </pre>
 *
 * 密钥派生（双方各自算，不在网络上传输）：
 * <pre>
 *   km     = SHA256(clientSecret + "|" + hwid + "|" + ts)
 *   encKey = km                              // AES-256-CBC
 *   macKey = SHA256(km + "|mac")             // HMAC-SHA256，覆盖 iv||ct
 * </pre>
 *
 * 为什么用 CBC+HMAC 而不是 GCM：Windows 侧 CNG 与 .NET Framework 都能直接做，
 * 老工具链（PowerShell 5.1 做的压测脚本）也能复算，联调成本低。
 *
 * 开关：neptune.auth.sign.envelope-enabled（默认 false，客户端接好再开）。
 */
@Service
public class ApiEnvelopeService {

    private static final Logger log = LoggerFactory.getLogger(ApiEnvelopeService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final boolean enabled;
    private final byte[] clientSecret;
    private final ObjectMapper json;

    public ApiEnvelopeService(@Value("${neptune.auth.sign.envelope-enabled:false}") boolean enabled,
                              @Value("${neptune.auth.sign.client-secret:}") String clientSecret,
                              ObjectMapper json) {
        this.enabled = enabled;
        this.clientSecret = (clientSecret == null ? "" : clientSecret).getBytes(StandardCharsets.UTF_8);
        this.json = json;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 是否是加密信封（带 X-Np-Enc 头且开了开关） */
    public boolean looksEncrypted(String encHeader) {
        return enabled && encHeader != null && ("1".equals(encHeader.trim()) || "aes".equalsIgnoreCase(encHeader.trim()));
    }

    /**
     * 解开信封，返回明文 JSON 字节。
     *
     * @param envelopeBody 客户端发来的 {"iv","ct","tag"}
     * @param hwid         请求头 X-Np-Hwid
     * @param ts           请求头 X-Np-Ts
     */
    public byte[] open(byte[] envelopeBody, String hwid, String ts) {
        try {
            JsonNode node = json.readTree(envelopeBody);
            String ivB64 = text(node, "iv");
            String ctB64 = text(node, "ct");
            String tagB64 = text(node, "tag");
            if (ivB64.isEmpty() || ctB64.isEmpty() || tagB64.isEmpty()) {
                throw new ApiCodeException(ApiCodes.ENC_BAD, "载荷格式不正确", 400);
            }
            byte[] iv = Base64.getDecoder().decode(ivB64);
            byte[] ct = Base64.getDecoder().decode(ctB64);
            byte[] tag = Base64.getDecoder().decode(tagB64);
            if (iv.length != 16) {
                throw new ApiCodeException(ApiCodes.ENC_BAD, "iv 长度不正确", 400);
            }

            byte[] km = deriveKeyMaterial(hwid, ts);
            byte[] macKey = sha256(concat(km, "|mac".getBytes(StandardCharsets.UTF_8)));

            // 先验 MAC 再解密（encrypt-then-MAC）
            byte[] expect = hmacSha256(macKey, concat(iv, ct));
            byte[] head = new byte[16];
            System.arraycopy(expect, 0, head, 0, 16);
            if (!MessageDigest.isEqual(head, tag)) {
                throw new ApiCodeException(ApiCodes.ENC_BAD, "载荷校验失败", 400);
            }

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(km, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(ct);
        } catch (ApiCodeException e) {
            throw e;
        } catch (Exception e) {
            log.debug("载荷解密失败", e);
            throw new ApiCodeException(ApiCodes.ENC_BAD, "载荷无法解密", 400);
        }
    }

    /** 客户端联调用：按同样的派生规则生成一份信封，便于自测 */
    public String sealForTest(String plainBody, String hwid, String ts) {
        try {
            byte[] km = deriveKeyMaterial(hwid, ts);
            byte[] macKey = sha256(concat(km, "|mac".getBytes(StandardCharsets.UTF_8)));
            byte[] iv = new byte[16];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(km, "AES"), new IvParameterSpec(iv));
            byte[] ct = cipher.doFinal(plainBody.getBytes(StandardCharsets.UTF_8));
            byte[] full = hmacSha256(macKey, concat(iv, ct));
            byte[] tag = new byte[16];
            System.arraycopy(full, 0, tag, 0, 16);
            return json.writeValueAsString(java.util.Map.of(
                    "iv", Base64.getEncoder().encodeToString(iv),
                    "ct", Base64.getEncoder().encodeToString(ct),
                    "tag", Base64.getEncoder().encodeToString(tag)));
        } catch (Exception e) {
            throw new IllegalStateException("seal 失败", e);
        }
    }

    private byte[] deriveKeyMaterial(String hwid, String ts) {
        String material = new String(clientSecret, StandardCharsets.UTF_8) + "|"
                + (hwid == null ? "" : hwid) + "|" + (ts == null ? "" : ts);
        return sha256(material.getBytes(StandardCharsets.UTF_8));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("");
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
