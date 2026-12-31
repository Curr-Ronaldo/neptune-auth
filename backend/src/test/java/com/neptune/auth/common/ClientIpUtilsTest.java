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
    void trustedLoopbackProxyUsesRealIpHeader() {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("127.0.0.1");
        r.addHeader("X-Real-IP", "27.190.254.65");
        assertEquals("27.190.254.65", ClientIpUtils.ipv4(r));
    }

    @Test
    void forwardedForIsNoLongerTrusted() {
        // 直连/代理伪造的 XFF 首值不再被采信：只有代理设置的 X-Real-IP 有效
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("127.0.0.1");
        r.addHeader("X-Forwarded-For", "192.0.2.10, 27.190.254.65");
        assertNull(ClientIpUtils.ipv4(r));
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

    @Test
    void normalizeKeepsIpv4() {
        assertEquals("1.2.3.4", ClientIpUtils.normalize("1.2.3.4"));
        assertEquals("1.2.3.4", ClientIpUtils.normalize("1.2.3.4:5678"));
        assertEquals("1.2.3.4", ClientIpUtils.normalize("::ffff:1.2.3.4"));
    }

    @Test
    void normalizeGroupsIpv6By64() {
        assertEquals("2001:db8:0:0::/64", ClientIpUtils.normalize("2001:db8::1"));
        assertEquals("2001:db8:0:1::/64", ClientIpUtils.normalize("2001:0db8:0000:0001:aaaa:bbbb:cccc:dddd"));
        assertEquals("2001:db8:0:1::/64", ClientIpUtils.normalize("[2001:db8:0:1::ffff]"));
        assertEquals(ClientIpUtils.normalize("2001:db8:0:1:aaaa::1"),
                ClientIpUtils.normalize("2001:db8:0:1:bbbb::2"));
    }

    @Test
    void normalizeInvalidReturnsNull() {
        assertNull(ClientIpUtils.normalize(""));
        assertNull(ClientIpUtils.normalize("not-an-ip"));
        assertNull(ClientIpUtils.normalize("1.2.3"));
    }
}
