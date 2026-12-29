package com.neptune.auth.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ClientIpUtilsTest {

    @Test
    void ipv6OnlyReturnsNull() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.addHeader("X-Forwarded-For", "2408:826a:9861:2a10:d4b8:bd5b:bb93:a9e3");
        r.setRemoteAddr("240e:338:9850:3b20:8f:28ec:67e0:2e88");
        assertNull(ClientIpUtils.ipv4(r));
    }

    @Test
    void trustedLoopbackProxyUsesNearestUntrustedHop() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("127.0.0.1");
        r.addHeader("X-Forwarded-For", "192.0.2.10, 27.190.254.65");
        assertEquals("27.190.254.65", ClientIpUtils.ipv4(r));
    }

    @Test
    void publicPeerCannotSpoofForwardedHeaders() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("198.51.100.30");
        r.addHeader("X-Forwarded-For", "192.0.2.10");
        r.addHeader("X-Real-IP", "192.0.2.11");
        assertEquals("198.51.100.30", ClientIpUtils.ipv4(r));
    }

    @Test
    void explicitlyTrustedProxyMayForwardButStopsAtUntrustedHop() {
        String key = "neptune.auth.trusted-proxy-ips";
        String prior = System.getProperty(key);
        try {
            System.setProperty(key, "10.0.0.5, 10.0.0.6");
            MockHttpServletRequest r = new MockHttpServletRequest();
            r.setRemoteAddr("10.0.0.5");
            r.addHeader("X-Forwarded-For", "192.0.2.10, 198.51.100.30, 10.0.0.6");
            assertEquals("198.51.100.30", ClientIpUtils.ipv4(r));
        } finally {
            if (prior == null) System.clearProperty(key);
            else System.setProperty(key, prior);
        }
    }

    @Test
    void loopbackOnlyIsNotReturnedAsClientAddress() {
        MockHttpServletRequest direct = new MockHttpServletRequest();
        direct.setRemoteAddr("127.0.0.1");
        assertNull(ClientIpUtils.ipv4(direct));

        MockHttpServletRequest forwarded = new MockHttpServletRequest();
        forwarded.setRemoteAddr("127.0.0.1");
        forwarded.addHeader("X-Forwarded-For", "127.0.0.1, 127.0.0.2");
        assertNull(ClientIpUtils.ipv4(forwarded));
    }

    @Test
    void malformedNearestHopFallsBackWithoutReturningLoopback() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("127.0.0.1");
        r.addHeader("X-Forwarded-For", "192.0.2.10, 2408:826a::1");
        assertNull(ClientIpUtils.ipv4(r));
    }

    @Test
    void mappedIpv6BecomesIpv4() {
        assertEquals("27.190.254.65", ClientIpUtils.toIpv4("::ffff:27.190.254.65"));
    }

    @Test
    void fallsBackToRealIpThenRemoteIpv4() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.addHeader("X-Real-IP", "240e:338::2");
        r.setRemoteAddr("10.0.0.5");
        assertEquals("10.0.0.5", ClientIpUtils.ipv4(r));

        MockHttpServletRequest r2 = new MockHttpServletRequest();
        r2.setRemoteAddr("127.0.0.1");
        r2.addHeader("X-Real-IP", "27.190.254.65");
        assertEquals("27.190.254.65", ClientIpUtils.ipv4(r2));
    }

    @Test
    void ipv4WithPortAndInvalidValues() {
        assertEquals("1.2.3.4", ClientIpUtils.toIpv4("1.2.3.4:5678"));
        assertNull(ClientIpUtils.toIpv4("999.1.1.1"));
        assertNull(ClientIpUtils.toIpv4(""));
        assertNull(ClientIpUtils.toIpv4(null));
    }
}
