package com.neptune.auth.config;

import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.mapper.ClientReleaseMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.service.*;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientHashFilterTest {
    private static final String HASH = "a".repeat(64);

    @Test void toggleRejectsUnknownAndAcceptsPublishedRelease() throws Exception {
        ApiSignService sign = mock(ApiSignService.class);
        ApiEnvelopeService envelope = mock(ApiEnvelopeService.class);
        ClientChallengeService challenge = mock(ClientChallengeService.class);
        ClientReleaseMapper releases = mock(ClientReleaseMapper.class);
        ClientAccessSettings settings = mock(ClientAccessSettings.class);
        when(sign.isEnabled()).thenReturn(true);
        when(settings.clientHashEnforce()).thenReturn(false, true, true, true);
        ClientRelease published = new ClientRelease();
        published.setSha256(HASH);
        published.setStatus(1);
        when(releases.selectList(any())).thenReturn(List.of(published));
        ClientSignFilter filter = new ClientSignFilter(sign, envelope, challenge, releases, settings,
                mock(ClientSessionMapper.class));
        AtomicInteger passed = new AtomicInteger();
        FilterChain chain = (req, res) -> passed.incrementAndGet();

        assertEquals(200, call(filter, chain, "/api/v1/client/status", null).getStatus());
        assertEquals(401, call(filter, chain, "/api/v1/client/status", null).getStatus());
        assertEquals(200, call(filter, chain, "/api/v1/client/status", HASH.toUpperCase()).getStatus());
        assertEquals(401, call(filter, chain, "/api/v1/client/status", "b".repeat(64)).getStatus());
        assertEquals(2, passed.get());
        verify(releases, times(1)).selectList(any());
    }

    @Test void versionAllowsUnknownHashButStillVerifiesRequestSignature() throws Exception {
        ApiSignService sign = mock(ApiSignService.class);
        when(sign.isEnabled()).thenReturn(true);
        ClientAccessSettings settings = mock(ClientAccessSettings.class);
        when(settings.clientHashEnforce()).thenReturn(true);
        ClientReleaseMapper releases = mock(ClientReleaseMapper.class);
        ClientSignFilter filter = new ClientSignFilter(sign, mock(ApiEnvelopeService.class),
                mock(ClientChallengeService.class), releases, settings, mock(ClientSessionMapper.class));
        AtomicInteger passed = new AtomicInteger();
        FilterChain chain = (req, res) -> passed.incrementAndGet();

        assertEquals(200, call(filter, chain, "/api/v1/client/version", "b".repeat(64)).getStatus());
        assertEquals(200, call(filter, chain, "/api/v1/client/version", null).getStatus());
        assertEquals(2, passed.get());
        verify(sign, times(2)).verify(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean());
        verifyNoInteractions(releases);
    }

    private MockHttpServletResponse call(ClientSignFilter filter, FilterChain chain, String path, String hash) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        if (hash != null) request.addHeader("X-Np-Client-Sha256", hash);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }
}
