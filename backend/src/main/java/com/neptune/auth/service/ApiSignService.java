package com.neptune.auth.service;

import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.ApiCodes;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 请求签名校验 + 响应签名。
 *
 * 契约见 docs/P0-1_逐文件diff.md §0.2 / §0.5：
 *   canonical = METHOD \n PATH \n TS \n SEQ \n CHALLENGE \n sha256hex(body)
 *   sign      = hex(HMAC_SHA256(k_req, canonical))
 *   响应签名   = base64(RSA_SHA256(priv, TS \n echoNonce \n sha256hex(body)))
 *
 * 默认关闭（sign.enabled=false），客户端改造完成后再开。
 */
@Service
public class ApiSignService {

    private static final Logger log = LoggerFactory.getLogger(ApiSignService.class);

    private final boolean enabled;
    private final boolean responseEnabled;
    private final long skewSeconds;
    private final byte[] hmacKey;
    private final String keyPath;

    /** hwid → 最后一次 seq（内存，10 分钟空闲自然淘汰由 Map 清理策略覆盖，见 checkSeq） */
    private final Map<String, Long> lastSeq = new ConcurrentHashMap<>();
    private final Map<String, Long> lastSeqTouched = new ConcurrentHashMap<>();

    private volatile PrivateKey privateKey;
    private volatile String publicKeyHex = "";

    public ApiSignService(@Value("${neptune.auth.sign.enabled:false}") boolean enabled,
                          @Value("${neptune.auth.sign.response-enabled:false}") boolean responseEnabled,
                          @Value("${neptune.auth.sign.client-secret}") String secret,
                          @Value("${neptune.auth.sign.skew-seconds:60}") long skewSeconds,
                          @Value("${neptune.auth.sign.server-key-path:./keys/server-sign.pem}") String keyPath) {
        this.enabled = enabled;
        this.responseEnabled = responseEnabled;
        this.skewSeconds = Math.max(5, skewSeconds);
        this.hmacKey = secret.getBytes(StandardCharsets.UTF_8);
        this.keyPath = keyPath;
    }

    @PostConstruct
    void init() {
        if (!responseEnabled) {
            log.info("响应签名未启用（neptune.auth.sign.response-enabled=false）");
            return;
        }
        try {
            privateKey = loadOrGenerateKey();
            RSAPublicKey pub = derivePublic((RSAPrivateCrtKey) privateKey);
            publicKeyHex = pub.getModulus().toString(16) + ":" + pub.getPublicExponent().toString(16);
            log.info("响应签名已启用，公钥 modulus:exponent = {}", publicKeyHex);
        } catch (Exception e) {
            log.error("响应签名密钥初始化失败，已降级为不签名", e);
            privateKey = null;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isResponseEnabled() {
        return responseEnabled && privateKey != null;
    }

    /** 请求验签；约定任何一项不符都抛 ApiCodeException（带 code） */
    public void verify(String method, String path, String ts, String seq, String nonce,
                       String hwid, String sig, byte[] body) {
        if (!enabled) {
            return;
        }
        if (isBlank(ts) || isBlank(seq) || isBlank(hwid)) {
            throw new ApiCodeException(ApiCodes.SIG_MISSING, "缺少签名头", 401);
        }
        long tsValue;
        long seqValue;
        try {
            tsValue = Long.parseLong(ts.trim());
            seqValue = Long.parseLong(seq.trim());
        } catch (NumberFormatException e) {
            throw new ApiCodeException(ApiCodes.SIG_MISSING, "签名头格式错误", 401);
        }
        if (Math.abs(Instant.now().getEpochSecond() - tsValue) > skewSeconds) {
            throw new ApiCodeException(ApiCodes.TS_SKEW, "请求时间戳超出窗口，请校准系统时间", 401);
        }
        checkSeq(hwid, seqValue);
        String expected = hmacHex(canonical(method, path, ts.trim(), seq.trim(),
                nonce == null ? "" : nonce.trim(), sha256Hex(body)));
        String actual = sig;
        if (actual == null || !MessageDigest.isEqual(
                expected.toLowerCase().getBytes(StandardCharsets.UTF_8),
                actual.toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            throw new ApiCodeException(ApiCodes.SIG_BAD, "请求签名无效", 401);
        }
    }

    /** canonical 的唯一实现：测试脚本必须与这里逐字节一致 */
    public String canonical(String method, String path, String ts, String seq,
                            String challenge, String bodySha256Hex) {
        return String.join("\n", method, path, ts, seq,
                challenge == null ? "" : challenge, bodySha256Hex);
    }

    public String sha256Hex(byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(body == null ? new byte[0] : body));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public String hmacHex(String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            return hex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 不可用", e);
        }
    }

    /** 序号单调：同一 hwid 的 seq 必须严格递增；空闲超过 10 分钟的计数直接重置 */
    private void checkSeq(String hwid, long seq) {
        long now = System.currentTimeMillis();
        Long touched = lastSeqTouched.get(hwid);
        if (touched != null && now - touched > 600_000L) {
            lastSeq.remove(hwid);
            lastSeqTouched.remove(hwid);
        }
        Long prev = lastSeq.get(hwid);
        if (prev != null && seq <= prev) {
            throw new ApiCodeException(ApiCodes.SEQ_REGRESS, "请求序号回退，疑似重放", 401);
        }
        lastSeq.put(hwid, seq);
        lastSeqTouched.put(hwid, now);
    }

    /** 响应签名：ts \n echoNonce \n sha256(body) */
    public String signResponse(long ts, String echoNonce, byte[] body) {
        if (!isResponseEnabled()) {
            return null;
        }
        try {
            String payload = ts + "\n" + (echoNonce == null ? "" : echoNonce) + "\n" + sha256Hex(body);
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            log.warn("响应签名失败", e);
            return null;
        }
    }

    public String getPublicKeyHex() {
        return publicKeyHex;
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    private PrivateKey loadOrGenerateKey() throws Exception {
        Path path = Path.of(keyPath);
        if (Files.exists(path)) {
            String pem = Files.readString(path, StandardCharsets.UTF_8)
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            return KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        }
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        writePem(path, pair.getPrivate().getEncoded());
        log.warn("已生成新的响应签名密钥：{}（请立即备份，删除后所有客户端验签会失效）", path.toAbsolutePath());
        return pair.getPrivate();
    }

    private void writePem(Path path, byte[] pkcs8) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8)).encodeToString(pkcs8);
        String pem = "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
        Files.writeString(path, pem, StandardCharsets.UTF_8);
    }

    private static RSAPublicKey derivePublic(RSAPrivateCrtKey key) throws Exception {
        java.security.spec.RSAPublicKeySpec spec =
                new java.security.spec.RSAPublicKeySpec(key.getModulus(), key.getPublicExponent());
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
