package com.neptune.auth.controller;

import com.neptune.auth.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClientAuthControllerIpTest {
    @Test
    void registerIgnoresSelfReportedBodyIp() {
        ClientAuthService auth = mock(ClientAuthService.class);
        ClientAuthController controller = new ClientAuthController(auth, mock(RedeemService.class),
                mock(ClientRechargeService.class), mock(ClientUnbindService.class), mock(ClientMetaService.class),
                mock(ClientChallengeService.class), mock(ClientDeviceService.class), mock(ClientTrustService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.30");
        request.addHeader("X-Forwarded-For", "192.0.2.10");
        controller.register(Map.of("username", "alice", "password", "password", "hwid", "device",
                "client_ip", "127.0.0.1"), request);
        verify(auth).register(eq("alice"), eq("password"), eq("device"), isNull(),
                eq("198.51.100.30"), isNull());
    }

    @Test
    void loginIgnoresBodyIpForSameNetworkRebind() {
        ClientAuthService auth = mock(ClientAuthService.class);
        ClientAuthController controller = new ClientAuthController(auth, mock(RedeemService.class),
                mock(ClientRechargeService.class), mock(ClientUnbindService.class), mock(ClientMetaService.class),
                mock(ClientChallengeService.class), mock(ClientDeviceService.class), mock(ClientTrustService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.30");
        request.addHeader("X-Forwarded-For", "192.0.2.10");
        controller.login(Map.of("username", "alice", "password", "password", "hwid", "new-device",
                "client_ip", "192.0.2.10"), request);
        verify(auth).login(eq("alice"), eq("password"), eq("new-device"),
                eq("198.51.100.30"), isNull(), eq(Map.of()), eq(false), isNull());
    }

    @Test
    void explicitCapabilityOnlyIsForwardedOnLoginAndHeartbeat() {
        ClientAuthService auth = mock(ClientAuthService.class);
        ClientAuthController controller = new ClientAuthController(auth, mock(RedeemService.class),
                mock(ClientRechargeService.class), mock(ClientUnbindService.class), mock(ClientMetaService.class),
                mock(ClientChallengeService.class), mock(ClientDeviceService.class), mock(ClientTrustService.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.30");
        controller.login(Map.of("username", "alice", "password", "password", "hwid", "device",
                "profile_lease_v", 1), request);
        verify(auth).login(eq("alice"), eq("password"), eq("device"), eq("198.51.100.30"),
                isNull(), eq(Map.of()), eq(true), isNull());
        controller.heartbeat(Map.of("session_id", "session", "hwid", "device"), request);
        verify(auth).heartbeat(eq("session"), eq("device"), eq("198.51.100.30"), isNull(), eq(false));
        controller.heartbeat(Map.of("session_id", "session", "hwid", "device", "profile_lease_v", 1), request);
        verify(auth).heartbeat(eq("session"), eq("device"), eq("198.51.100.30"), isNull(), eq(true));
        controller.heartbeat(Map.of("session_id", "session", "hwid", "device",
                "profile_lease_v", 1, "client_ip", "192.0.2.10"), request);
        verify(auth, times(2)).heartbeat(eq("session"), eq("device"), eq("198.51.100.30"), isNull(), eq(true));
    }
}
