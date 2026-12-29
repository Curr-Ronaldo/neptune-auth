package com.neptune.auth.service;

import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.ApiCodes;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class ApiSignServiceTest {
    private final ApiSignService service = new ApiSignService(true, false, "test-secret", 60, "unused", "rsa2048");
    private final byte[] body = "payload".getBytes(StandardCharsets.UTF_8);

    private String signature(String ts, String seq) {
        return service.hmacHex(service.canonical("POST", "/api/v1/client/login", ts, seq, "nonce",
                service.sha256Hex(body)));
    }

    private void verify(String hwid, String ts, String seq, String sig) {
        service.verify("POST", "/api/v1/client/login", ts, seq, "nonce", hwid, "client-sha", sig, body, false);
    }

    @Test
    void badSignatureDoesNotConsumeSequence() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        ApiCodeException bad = assertThrows(ApiCodeException.class,
                () -> verify("device", ts, "100", "invalid"));
        assertEquals(ApiCodes.SIG_BAD, bad.getCode());
        assertDoesNotThrow(() -> verify("device", ts, "1", signature(ts, "1")));
        ApiCodeException replay = assertThrows(ApiCodeException.class,
                () -> verify("device", ts, "1", signature(ts, "1")));
        assertEquals(ApiCodes.SEQ_REGRESS, replay.getCode());
    }

    @Test
    void concurrentRequestsWithSameSequenceOnlyOneSucceeds() throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String sig = signature(ts, "1");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = pool.submit(() -> attempt(start, ts, sig));
            Future<Boolean> second = pool.submit(() -> attempt(start, ts, sig));
            start.countDown();
            assertNotEquals(first.get(), second.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void v2CanonicalBindsHwidAndClientSha() {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String bodyHash = service.sha256Hex(body);
        String base = service.canonical2("POST", "/api/v1/client/login", ts, "1", "n", "hw1", "sha1", bodyHash);
        String otherHwid = service.canonical2("POST", "/api/v1/client/login", ts, "1", "n", "hw2", "sha1", bodyHash);
        String otherSha = service.canonical2("POST", "/api/v1/client/login", ts, "1", "n", "hw1", "sha2", bodyHash);
        assertNotEquals(base, otherHwid);
        assertNotEquals(base, otherSha);

        String sig = service.hmacHex(base);
        assertDoesNotThrow(() -> service.verify("POST", "/api/v1/client/login", ts, "1", "n",
                "hw1", "sha1", sig, body, true));
        ApiCodeException bad = assertThrows(ApiCodeException.class, () -> service.verify(
                "POST", "/api/v1/client/login", ts, "2", "n", "hw1", "sha2", sig, body, true));
        assertEquals(ApiCodes.SIG_BAD, bad.getCode());
    }

    @Test
    void deviceSignatureVerifiesAndRejectsTamper() throws Exception {
        java.security.KeyPairGenerator gen = java.security.KeyPairGenerator.getInstance("Ed25519");
        java.security.KeyPair kp = gen.generateKeyPair();
        byte[] spki = kp.getPublic().getEncoded();
        byte[] raw = java.util.Arrays.copyOfRange(spki, spki.length - 32, spki.length);
        String pubB64 = java.util.Base64.getEncoder().encodeToString(raw);
        String msg = "device-canonical";
        java.security.Signature signer = java.security.Signature.getInstance("Ed25519");
        signer.initSign(kp.getPrivate());
        signer.update(msg.getBytes(StandardCharsets.UTF_8));
        String sigB64 = java.util.Base64.getEncoder().encodeToString(signer.sign());
        assertTrue(service.verifyDeviceSignature(pubB64, msg, sigB64));
        assertFalse(service.verifyDeviceSignature(pubB64, msg + "x", sigB64));
        assertFalse(service.verifyDeviceSignature("AAAA", msg, sigB64));
    }

    private boolean attempt(CountDownLatch start, String ts, String sig) throws InterruptedException {
        start.await();
        try {
            verify("concurrent-device", ts, "1", sig);
            return true;
        } catch (ApiCodeException e) {
            assertEquals(ApiCodes.SEQ_REGRESS, e.getCode());
            return false;
        }
    }
}
