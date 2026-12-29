package com.neptune.auth.config;

import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.service.*;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientDeviceFilterTest {
    private static final String SECRET = "test-secret";

    private static String pubB64(KeyPair kp) {
        byte[] spki = kp.getPublic().getEncoded();
        return Base64.getEncoder().encodeToString(Arrays.copyOfRange(spki, spki.length - 32, spki.length));
    }

    private static MockHttpServletRequest signedRequest(String path, String body, String hwid, KeyPair kp,
                                                        boolean tamperDeviceSig) throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String seq = String.valueOf(System.nanoTime());
        String csha = "c".repeat(64);
        String nonce = "";
        String bh = sha256Hex(body.getBytes(StandardCharsets.UTF_8));
        String canon = String.join("\n", "POST", path, ts, seq, nonce, hwid, csha, bh);
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String hmac = hex(mac.doFinal(canon.getBytes(StandardCharsets.UTF_8)));
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(kp.getPrivate());
        s.update(canon.getBytes(StandardCharsets.UTF_8));
        byte[] sig = s.sign();
        if (tamperDeviceSig) sig[0] ^= 0x01;

        MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
        req.setContent(body.getBytes(StandardCharsets.UTF_8));
        req.addHeader("X-Np-Proto", "3");
        req.addHeader("X-Np-Hwid", hwid);
        req.addHeader("X-Np-Ts", ts);
        req.addHeader("X-Np-Seq", seq);
        req.addHeader("X-Np-Sig", hmac);
        req.addHeader("X-Np-Client-Sha256", csha);
        req.addHeader("X-Np-Device-Pubkey", pubB64(kp));
        req.addHeader("X-Np-Device-Sig", Base64.getEncoder().encodeToString(sig));
        return req;
    }

    private static String sha256Hex(byte[] data) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    @Test
    void validDeviceSignaturePassesAndTamperOrBoundKeyMismatchFails() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = gen.generateKeyPair();
        KeyPair other = gen.generateKeyPair();

        ApiSignService sign = new ApiSignService(true, false, SECRET, 60, "unused", "ed25519");
        ClientSessionMapper sessions = mock(ClientSessionMapper.class);
        ClientSession session = new ClientSession();
        session.setSessionId("s1");
        session.setDevicePubkey(pubB64(kp));
        when(sessions.selectOne(any())).thenReturn(session);

        ClientSignFilter filter = new ClientSignFilter(sign, mock(ApiEnvelopeService.class),
                mock(ClientChallengeService.class), mock(com.neptune.auth.mapper.ClientReleaseMapper.class),
                mock(ClientAccessSettings.class), sessions);
        FilterChain chain = (req, res) -> {};
        String body = "{\"session_id\":\"s1\",\"hwid\":\"hw1\"}";

        MockHttpServletResponse ok = new MockHttpServletResponse();
        filter.doFilter(signedRequest("/api/v1/client/heartbeat", body, "hw1", kp, false), ok, chain);
        assertEquals(200, ok.getStatus());

        MockHttpServletResponse tampered = new MockHttpServletResponse();
        filter.doFilter(signedRequest("/api/v1/client/heartbeat", body, "hw2", kp, true), tampered, chain);
        assertEquals(401, tampered.getStatus());

        // 设备签名自身有效，但会话绑定的公钥是另一把：必须拒绝
        MockHttpServletRequest mismatch = signedRequest("/api/v1/client/heartbeat", body, "hw3", other, false);
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        // 该请求的签名公钥是 other，而会话 s1 绑定 kp -> 401
        filter.doFilter(mismatch, rejected, chain);
        assertEquals(401, rejected.getStatus());
    }

    @Test
    void proto3WithoutDeviceHeadersIsRejected() throws Exception {
        ApiSignService sign = new ApiSignService(true, false, SECRET, 60, "unused", "ed25519");
        ClientSignFilter filter = new ClientSignFilter(sign, mock(ApiEnvelopeService.class),
                mock(ClientChallengeService.class), mock(com.neptune.auth.mapper.ClientReleaseMapper.class),
                mock(ClientAccessSettings.class), mock(ClientSessionMapper.class));
        String path = "/api/v1/client/version";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String seq = String.valueOf(System.nanoTime());
        String hwid = "h";
        String csha = "c".repeat(64);
        String bh = sha256Hex(new byte[0]);
        String canon = String.join("\n", "GET", path, ts, seq, "", hwid, csha, bh);
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
        req.addHeader("X-Np-Proto", "3");
        req.addHeader("X-Np-Hwid", hwid);
        req.addHeader("X-Np-Ts", ts);
        req.addHeader("X-Np-Seq", seq);
        req.addHeader("X-Np-Client-Sha256", csha);
        req.addHeader("X-Np-Sig", hex(mac.doFinal(canon.getBytes(StandardCharsets.UTF_8))));
        MockHttpServletResponse res = new MockHttpServletResponse();
        AtomicInteger passed = new AtomicInteger();
        filter.doFilter(req, res, (rq, rs) -> passed.incrementAndGet());
        assertEquals(401, res.getStatus());
        assertEquals(0, passed.get());
    }
}
