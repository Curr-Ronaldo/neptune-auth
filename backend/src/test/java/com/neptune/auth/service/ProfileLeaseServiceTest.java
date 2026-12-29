package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ProfileLeaseServiceTest {
    private static SystemSetting setting(String key, String value) {
        SystemSetting s = new SystemSetting();
        s.setKeyName(key);
        s.setKeyValue(value);
        return s;
    }

    private static SystemSettingMapper mapper(String timestamp, String size, String uWorld) {
        SystemSettingMapper mapper = mock(SystemSettingMapper.class);
        when(mapper.selectOne(any())).thenReturn(
                setting(ProfileLeaseService.KEY_IMAGE_TIMESTAMP, timestamp),
                setting(ProfileLeaseService.KEY_IMAGE_SIZE, size),
                setting(ProfileLeaseService.KEY_U_WORLD, uWorld),
                setting(ProfileLeaseService.KEY_IMAGE_TIMESTAMP, timestamp),
                setting(ProfileLeaseService.KEY_IMAGE_SIZE, size),
                setting(ProfileLeaseService.KEY_U_WORLD, uWorld));
        return mapper;
    }

    @Test
    void signedLeaseBindsSessionHwidExpiryAndImage() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        ApiSignService signer = mock(ApiSignService.class);
        when(signer.isResponseEnabled()).thenReturn(true);
        when(signer.getAlgorithm()).thenReturn("ed25519");
        when(signer.signToken(anyString())).thenAnswer(invocation -> {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(pair.getPrivate());
            signature.update(invocation.<String>getArgument(0).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        });
        ProfileLeaseService lease = new ProfileLeaseService(signer,
                mapper("0x6b1fc8c3", "0x1dc47000", "0x15e70b58"));
        ClientSession session = new ClientSession();
        session.setSessionId("session-a");
        session.setHwid("ab-cd");
        session.setExpireAt(LocalDateTime.now().plusMinutes(3));
        LocalDateTime accountExpiry = LocalDateTime.now().plusMinutes(2);
        Map<String, Object> response = new LinkedHashMap<>();
        lease.issue(response, session, accountExpiry);
        assertEquals(3, response.size());
        assertEquals(0x15e70b58L, response.get("profile_lease_value"));
        long expiry = ((Number) response.get("profile_lease_expire_at")).longValue();
        assertEquals(accountExpiry.atZone(ZoneId.systemDefault()).toEpochSecond(), expiry);
        String payload = "neptune-profile-v1|session-a|AB-CD|" + expiry + "|"
                + Long.parseLong("6b1fc8c3", 16) + "|" + Long.parseLong("1dc47000", 16)
                + "|" + Long.parseLong("15e70b58", 16);
        byte[] bytes = Base64.getDecoder().decode((String) response.get("profile_lease_signature"));
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(pair.getPublic());
        verifier.update(payload.getBytes(StandardCharsets.UTF_8));
        assertTrue(verifier.verify(bytes));
        verifier.initVerify(pair.getPublic());
        verifier.update(payload.replace("session-a", "session-b").getBytes(StandardCharsets.UTF_8));
        assertFalse(verifier.verify(bytes));
        verifier.initVerify(pair.getPublic());
        verifier.update(payload.replace("AB-CD", "AB-CE").getBytes(StandardCharsets.UTF_8));
        assertFalse(verifier.verify(bytes));
        verifier.initVerify(pair.getPublic());
        verifier.update(payload.replace("|" + expiry + "|", "|" + (expiry + 1) + "|").getBytes(StandardCharsets.UTF_8));
        assertFalse(verifier.verify(bytes));
        verifier.initVerify(pair.getPublic());
        verifier.update((payload + "1").getBytes(StandardCharsets.UTF_8));
        assertFalse(verifier.verify(bytes));
    }

    @Test
    void missingConfigurationOrKeyFailsClosed() {
        ApiSignService signer = mock(ApiSignService.class);
        when(signer.isResponseEnabled()).thenReturn(true);
        when(signer.getAlgorithm()).thenReturn("ed25519");
        assertThrows(BusinessException.class,
                () -> new ProfileLeaseService(signer, mapper("", "100", "10"))
                        .requireAvailable());
        assertThrows(BusinessException.class,
                () -> new ProfileLeaseService(signer, mapper("2", "100", "100"))
                        .requireAvailable());
        new ProfileLeaseService(signer, mapper("2", "0100", "10")).requireAvailable();
        when(signer.isResponseEnabled()).thenReturn(false);
        assertThrows(BusinessException.class,
                () -> new ProfileLeaseService(signer, mapper("2", "100", "10"))
                        .requireAvailable());
    }

    @Test
    void adminValidationRejectsOutOfRangeAndWorldAtImageSize() {
        assertThrows(BusinessException.class, () -> ProfileLeaseService
                .validateSetting(ProfileLeaseService.KEY_IMAGE_SIZE, "0"));
        assertThrows(BusinessException.class, () -> ProfileLeaseService
                .validateSetting(ProfileLeaseService.KEY_U_WORLD, "0x100000000"));
        assertThrows(BusinessException.class, () -> ProfileLeaseService
                .validateSettings("1", "100", "100"));
        ProfileLeaseService.validateSettings("0x6b1fc8c3", "0x1dc47000", "0x15e70b58");
    }
}
