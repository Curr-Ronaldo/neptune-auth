package com.neptune.auth.config;

import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.service.ApiSignService;
import com.neptune.auth.service.ClientChallengeService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;

/**
 * 客户端签名过滤器（P0-1）。
 *
 * 只在 neptune.auth.sign.enabled=true 时生效；关闭时行为与改造前完全一致。
 * 处理顺序（顺序本身是安全设计）：
 *   1 校验ts窗口 / seq单调 / HMAC
 *   2 签名通过后才消费 nonce（否则坏签名能替人耗掉 challenge）
 *   3 转发请求（body 可重读）
 *   4 需要时给响应加签名头
 *
 * 开关：neptune.auth.sign.enabled / response-enabled
 */
@Component
public class ClientSignFilter extends OncePerRequestFilter {

    /** 需要一次性 challenge 的端点（其余只要 Ts/Seq/Sig） */
    private static final Set<String> NONCE_PATHS = Set.of(
            "/api/v1/client/login",
            "/api/v1/client/recharge",
            "/api/v1/client/unbind",
            "/api/v1/client/password");

    private final ApiSignService signService;
    private final ClientChallengeService challengeService;

    public ClientSignFilter(ApiSignService signService,
                            ClientChallengeService challengeService) {
        this.signService = signService;
        this.challengeService = challengeService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean shouldSign = signService.isEnabled()
                && path.startsWith("/api/v1/client/")
                && !"OPTIONS".equalsIgnoreCase(request.getMethod());

        if (!shouldSign) {
            chain.doFilter(request, response);
            return;
        }

        CachedBodyRequestWrapper cached = new CachedBodyRequestWrapper(request);
        String hwid = cached.getHeader("X-Np-Hwid");
        String nonce = cached.getHeader("X-Np-Nonce");

        try {
            signService.verify(
                    cached.getMethod(),
                    path,
                    cached.getHeader("X-Np-Ts"),
                    cached.getHeader("X-Np-Seq"),
                    nonce,
                    hwid,
                    cached.getHeader("X-Np-Sig"),
                    cached.getBody());

            if (NONCE_PATHS.contains(path)) {
                challengeService.consume(nonce, hwid);
            }
        } catch (BusinessException ex) {
            // 过滤器在 DispatcherServlet 之前执行，@RestControllerAdvice 抓不到这里的异常：
            // 必须自己写响应，否则会变成 Spring 默认的 500 JSON
            writeJson(response, ex.getStatus(), ex.getMessage(),
                    ex instanceof ApiCodeException ac ? ac.getCode() : null);
            return;
        }

        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
        chain.doFilter(cached, wrapped);

        if (signService.isResponseEnabled()) {
            byte[] body = wrapped.getContentAsByteArray();
            long ts = Instant.now().getEpochSecond();
            String signature = signService.signResponse(ts, nonce, body);
            if (signature != null) {
                wrapped.setHeader("X-Np-Ts", String.valueOf(ts));
                wrapped.setHeader("X-Np-Sign", signature);
            }
        }
        wrapped.copyBodyToResponse();
    }

    private void writeJson(HttpServletResponse response, int status, String message, String code)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json; charset=utf-8");
        String body = code == null || code.isBlank()
                ? "{\"error\":" + quote(message) + "}"
                : "{\"error\":" + quote(message) + ",\"code\":" + quote(code) + "}";
        response.getWriter().write(body);
        response.getWriter().flush();
    }

    private static String quote(String s) {
        if (s == null) {
            return "\"\"";
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
