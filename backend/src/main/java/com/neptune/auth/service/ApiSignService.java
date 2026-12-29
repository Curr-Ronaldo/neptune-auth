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
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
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

    private volatile java.security.KeyPair keyPair;
    private volatile PrivateKey privateKey;
    private volatile String publicKeyHex = "";
    /** 响应签名算法：rsa2048 / ecdsa-p256 / ed25519 */
    private volatile String algorithm = "rsa2048";
    /** 客户端据此选验签分支 */
    private volatile String keyId = "rsa2048-v1";
    /** 公钥 SPKI（base64，客户端用 CNG 直接导入） */
    private volatile String publicKeySpki = "";

    public ApiSignService(@Value("${neptune.auth.sign.enabled:false}") boolean enabled,
                          @Value("${neptune.auth.sign.response-enabled:false}") boolean responseEnabled,
                          @Value("${neptune.auth.sign.client-secret}") String secret,
                          @Value("${neptune.auth.sign.skew-seconds:60}") long skewSeconds,
                          @Value("${neptune.auth.sign.server-key-path:./keys/server-sign.pem}") String keyPath,
                          @Value("${neptune.auth.sign.algorithm:rsa2048}") String algorithm) {
        this.enabled = enabled;
        this.responseEnabled = responseEnabled;
        this.skewSeconds = Math.max(5, skewSeconds);
        this.hmacKey = secret.getBytes(StandardCharsets.UTF_8);
        this.keyPath = keyPath;
        this.algorithm = normalizeAlg(algorithm);
        this.keyId = this.algorithm + "-v1";
    }

    @PostConstruct
    void init() {
        if (!responseEnabled) {
            log.info("响应签名未启用（neptune.auth.sign.response-enabled=false）");
            return;
        }
        try {
            String alg = algorithm;
            keyPair = loadOrGenerateKeyPair();
            privateKey = keyPair.getPrivate();
            publicKeySpki = Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
            if ("rsa2048".equals(alg)) {
                RSAPublicKey pub = derivePublic((RSAPrivateCrtKey) privateKey);
                publicKeyHex = pub.getModulus().toString(16) + ":" + pub.getPublicExponent().toString(16);
            } else {
                publicKeyHex = publicKeySpki;
            }
            log.info("响应签名已启用，算法={} keyId={} 公钥(SPKI base64)={}", algorithm, keyId, publicKeySpki);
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

    /** 请求验签；约定任何一项不符都抛 ApiCodeException（带 code）。proto2=true 时启用 v2 canonical。 */
    public void verify(String method, String path, String ts, String seq, String nonce,
                       String hwid, String clientSha256, String sig, byte[] body, boolean proto2) {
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
        String expected = hmacHex(proto2
                ? canonical2(method, path, ts.trim(), seq.trim(),
                nonce == null ? "" : nonce.trim(), hwid == null ? "" : hwid.trim(),
                clientSha256 == null ? "" : clientSha256.trim(), sha256Hex(body))
                : canonical(method, path, ts.trim(), seq.trim(),
                nonce == null ? "" : nonce.trim(), sha256Hex(body)));
        String actual = sig;
        if (actual == null || !MessageDigest.isEqual(
                expected.toLowerCase().getBytes(StandardCharsets.UTF_8),
                actual.toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            throw new ApiCodeException(ApiCodes.SIG_BAD, "请求签名无效", 401);
        }
        checkSeq(hwid, seqValue);
    }

    /**
     * 设备 Ed25519 签名校验（proto3）：pubkeyBase64 为 32 字节裸公钥，signatureBase64 为 64 字节签名，
     * message 为 v2 canonical（UTF-8）。
     */
    public boolean verifyDeviceSignature(String pubkeyBase64, String message, String signatureBase64) {
        if (pubkeyBase64 == null || message == null || signatureBase64 == null) return false;
        try {
            byte[] raw = Base64.getDecoder().decode(pubkeyBase64.trim());
            byte[] sig = Base64.getDecoder().decode(signatureBase64.trim());
            if (raw.length != 32 || sig.length != 64) return false;
            byte[] prefix = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
            byte[] spki = new byte[prefix.length + raw.length];
            System.arraycopy(prefix, 0, spki, 0, prefix.length);
            System.arraycopy(raw, 0, spki, prefix.length, raw.length);
            java.security.PublicKey pub = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(spki));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(pub);
            verifier.update(message.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(sig);
        } catch (Exception e) {
            return false;
        }
    }

    /** 兼容旧客户端（proto2=false）的 canonical。 */
    public String canonical(String method, String path, String ts, String seq,
                            String challenge, String bodySha256Hex) {
        return String.join("\n", method, path, ts, seq,
                challenge == null ? "" : challenge, bodySha256Hex);
    }

    /**
     * v2 canonical：设备头（hwid）与客户端哈希也进入签名——改这两个头而不重算签名会直接 401。
     * 签名格式由客户端请求头 X-Np-Proto: 2 选择，旧客户端继续走 v1。
     */
    public String canonical2(String method, String path, String ts, String seq,
                             String challenge, String hwid, String clientSha256,
                             String bodySha256Hex) {
        return String.join("\n", method, path, ts, seq,
                challenge == null ? "" : challenge,
                hwid == null ? "" : hwid,
                clientSha256 == null ? "" : clientSha256,
                bodySha256Hex);
    }

    public String sha256Hex(byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(body == null ? new byte[0] : body));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * 会话密钥派生：HMAC(client-secret, "neptune-session-v1|session|hwid")。
     * 客户端在 VMP 保护的函数里用同一公式派生，再对完整性上报做 proof。
     */
    public String sessionKeyHex(String sessionId, String hwid) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));
            String data = "neptune-session-v1|" + (sessionId == null ? "" : sessionId) + "|"
                    + (hwid == null ? "" : hwid);
            return hex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 不可用", e);
        }
    }

    /**
     * 校验完整性上报的会话 proof：HMAC(session_key, "integrity|session|sha256(items))。
     * 证明客户端 VMP 保护的派生函数真的执行过；校验失败由调用方记风控。
     */
    public boolean verifySessionProof(String sessionId, String hwid, String itemsSha256Hex, String proof) {
        return verifySessionProof(sessionId, hwid, itemsSha256Hex, proof, "integrity");
    }

    /**
     * 按 scope 校验会话 proof：HMAC(session_key, "<scope>|session|sha256(payload))。
     * scope=integrity（完整性上报）或 env（环境检测上报，payload = items + deleted）。
     */
    public boolean verifySessionProof(String sessionId, String hwid, String itemsSha256Hex, String proof,
                                      String scope) {
        if (sessionId == null || sessionId.isBlank() || hwid == null || hwid.isBlank()
                || itemsSha256Hex == null || proof == null || proof.isBlank()) {
            return false;
        }
        try {
            String keyHex = sessionKeyHex(sessionId, hwid);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keyHex.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String data = (scope == null || scope.isBlank() ? "integrity" : scope)
                    + "|" + sessionId + "|" + itemsSha256Hex;
            String expected = hex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    proof.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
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
        lastSeq.compute(hwid, (key, prev) -> {
            Long touched = lastSeqTouched.get(key);
            if (prev != null && (touched == null || now - touched <= 600_000L) && seq <= prev) {
                throw new ApiCodeException(ApiCodes.SEQ_REGRESS, "请求序号回退，疑似重放", 401);
            }
            lastSeqTouched.put(key, now);
            return seq;
        });
    }

    /**
     * 响应签名：proto2 时为 method \n path \n ts \n echoNonce \n sha256(body)
     * （绑定方法与路径，防跨接口重放）；旧客户端继续用 ts \n echoNonce \n sha256(body)。
     */
    public String signResponse(String method, String path, long ts, String echoNonce,
                               byte[] body, boolean proto2) {
        if (!isResponseEnabled()) {
            return null;
        }
        try {
            String payload = proto2
                    ? (method == null ? "" : method) + "\n" + (path == null ? "" : path) + "\n"
                    + ts + "\n" + (echoNonce == null ? "" : echoNonce) + "\n" + sha256Hex(body)
                    : ts + "\n" + (echoNonce == null ? "" : echoNonce) + "\n" + sha256Hex(body);
            Signature signer = Signature.getInstance(switch (algorithm) {
                case "ecdsa-p256" -> "SHA256withECDSA";
                case "ed25519" -> "Ed25519";
                default -> "SHA256withRSA";
            });
            signer.initSign(privateKey);
            signer.update(payload.getBytes(StandardCharsets.UTF_8));
            byte[] sig = signer.sign();
            // ECDSA 的 JDK 签名是 DER，转成 r||s（64 字节）方便 CNG 直接验
            if ("ecdsa-p256".equals(algorithm)) {
                sig = derToRawEcdsa(sig);
            }
            return Base64.getEncoder().encodeToString(sig);
        } catch (Exception e) {
            log.warn("响应签名失败", e);
            return null;
        }
    }

    /**
     * 签发会话令牌：Ed25519 签名 payload，返回 base64（客户端用内置 Ed25519 公钥验签）。
     * payload 由调用方按 "neptune-token-v1|session|HWID|expire_at|features" 拼好。
     * 只有 ed25519 算法可用；其它算法返回 null（客户端会因缺少令牌而拒绝登录）。
     */
    public String signToken(String payload) {
        if (!isResponseEnabled() || !"ed25519".equals(algorithm) || payload == null) {
            return null;
        }
        try {
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            log.warn("会话令牌签名失败", e);
            return null;
        }
    }

    public String getPublicKeyHex() {
        return publicKeyHex;
    }

    public String getAlgorithm() {
        return algorithm;
    }

    public String getKeyId() {
        return keyId;
    }

    /** 公钥 SPKI（base64）；客户端导入后按 keyId 选验签算法 */
    public String getPublicKeySpki() {
        return publicKeySpki;
    }

    private String algJca() {
        return switch (algorithm) {
            case "ecdsa-p256" -> "EC";
            case "ed25519" -> "Ed25519";
            default -> "RSA";
        };
    }

    private static String normalizeAlg(String raw) {
        if (raw == null || raw.isBlank()) {
            return "rsa2048";
        }
        String a = raw.trim().toLowerCase(java.util.Locale.ROOT).replace("_", "-");
        return switch (a) {
            case "ecdsa", "ecdsa-p256", "ec256", "p256" -> "ecdsa-p256";
            case "ed25519", "ed-25519", "eddsa" -> "ed25519";
            default -> "rsa2048";
        };
    }

    /** DER 编码的 ECDSA 签名 → r||s 各 32 字节 */
    private static byte[] derToRawEcdsa(byte[] der) {
        java.io.ByteArrayOutputStream rOut = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream sOut = new java.io.ByteArrayOutputStream();
        int i = 0;
        if (der[i++] != 0x30) {
            throw new IllegalStateException("ECDSA 签名格式异常");
        }
        int lenByte = der[i++] & 0xff;
        if ((lenByte & 0x80) != 0) {
            int n = lenByte & 0x7f;
            i += n;
        }
        for (int part = 0; part < 2; part++) {
            if (der[i++] != 0x02) {
                throw new IllegalStateException("ECDSA 签名 R/S 格式异常");
            }
            int len = der[i++] & 0xff;
            while (len > 0 && der[i] == 0) {
                i++;
                len--;
            }
            java.io.ByteArrayOutputStream target = part == 0 ? rOut : sOut;
            for (int k = 0; k < 32 - len; k++) {
                target.write(0);
            }
            target.write(der, i, len);
            i += len;
        }
        byte[] out = new byte[64];
        System.arraycopy(rOut.toByteArray(), 0, out, 0, 32);
        System.arraycopy(sOut.toByteArray(), 0, out, 32, 32);
        return out;
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    /**
     * 载入或生成密钥对：支持 rsa2048 / ecdsa-p256 / ed25519。
     *
     * 私钥存 PKCS#8 PEM；公钥（SPKI）另存 <keyPath>.pub，保证重启后公钥不变。
     */
    private java.security.KeyPair loadOrGenerateKeyPair() throws Exception {
        Path path = Path.of(keyPath.replace(".pem", "-" + algorithm + ".pem"));
        Path pubPath = Path.of(path + ".pub");

        if (Files.exists(path) && Files.exists(pubPath)) {
            String pem = Files.readString(path, StandardCharsets.UTF_8)
                    .replace("-----BEGIN PRIVATE KEY-----", "")
                    .replace("-----END PRIVATE KEY-----", "")
                    .replaceAll("\\s", "");
            PrivateKey priv = KeyFactory.getInstance(algJca())
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
            byte[] spki = Base64.getDecoder().decode(Files.readString(pubPath, StandardCharsets.UTF_8).trim());
            PublicKey pub = KeyFactory.getInstance(algJca())
                    .generatePublic(new X509EncodedKeySpec(spki));
            return new java.security.KeyPair(pub, priv);
        }

        KeyPair pair;
        switch (algorithm) {
            case "ecdsa-p256" -> {
                KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
                gen.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
                pair = gen.generateKeyPair();
            }
            case "ed25519" -> pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            default -> {
                KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
                gen.initialize(2048);
                pair = gen.generateKeyPair();
            }
        }
        writePem(path, pair.getPrivate().getEncoded());
        Files.writeString(pubPath, Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                StandardCharsets.UTF_8);
        log.warn("已生成新的响应签名密钥（{}）：{}（请备份，删除后所有客户端验签会失效）",
                algorithm, path.toAbsolutePath());
        return pair;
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
