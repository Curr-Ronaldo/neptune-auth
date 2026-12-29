package com.neptune.auth.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.mapper.ClientReleaseMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.service.ClientAccessSettings;
import com.neptune.auth.service.ApiEnvelopeService;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
            "/api/v1/client/trial",
            "/api/v1/client/recharge",
            "/api/v1/client/unbind",
            "/api/v1/client/password");

    private final ApiSignService signService;
    private final ApiEnvelopeService envelopeService;
    private final ClientChallengeService challengeService;
    private final ClientReleaseMapper releaseMapper;
    /** 客户端 exe 哈希校验（X-Np-Client-Sha256 必须命中 client_release 表） */
    private final ClientAccessSettings accessSettings;
    /** 设备公钥绑定：带 session_id 的 proto3 请求核对会话绑定的公钥 */
    private final ClientSessionMapper sessionMapper;
    private volatile Set<String> knownClientHashes = Set.of();
    private volatile long knownClientHashesAt = 0L;
    private volatile boolean hashEnforcementWasEnabled = false;

    public ClientSignFilter(ApiSignService signService,
                            ApiEnvelopeService envelopeService,
                            ClientChallengeService challengeService,
                            ClientReleaseMapper releaseMapper,
                            ClientAccessSettings accessSettings,
                            ClientSessionMapper sessionMapper) {
        this.signService = signService;
        this.envelopeService = envelopeService;
        this.challengeService = challengeService;
        this.releaseMapper = releaseMapper;
        this.accessSettings = accessSettings;
        this.sessionMapper = sessionMapper;
    }

    /** 发布版本表里的可用 exe SHA-256（60 秒缓存，避免每请求查库） */
    private boolean isKnownClientHash(String hash) {
        if (hash == null || !hash.matches("(?i:[0-9a-f]{64})")) return false;
        long now = System.currentTimeMillis();
        if (!hashEnforcementWasEnabled || now - knownClientHashesAt > 60_000L) {
            List<ClientRelease> rows = releaseMapper.selectList(new LambdaQueryWrapper<ClientRelease>()
                    .eq(ClientRelease::getStatus, 1));
            // 最低允许版本：所有已发布版本里 max(minVersion)。低于它的旧版本哈希视为已吊销。
            String minAllowed = null;
            for (ClientRelease r : rows) {
                if (r.getMinVersion() != null && !r.getMinVersion().isBlank()
                        && (minAllowed == null || compareVersion(r.getMinVersion(), minAllowed) > 0)) {
                    minAllowed = r.getMinVersion();
                }
            }
            Set<String> fresh = new HashSet<>();
            for (ClientRelease r : rows) {
                if (r.getSha256() == null || !r.getSha256().matches("(?i:[0-9a-f]{64})")) continue;
                if (minAllowed != null && r.getVersion() != null
                        && compareVersion(r.getVersion(), minAllowed) < 0) continue;
                fresh.add(r.getSha256().toLowerCase(Locale.ROOT));
            }
            knownClientHashes = fresh;
            knownClientHashesAt = now;
            hashEnforcementWasEnabled = true;
        }
        return knownClientHashes.contains(hash.toLowerCase(Locale.ROOT));
    }

    private static int compareVersion(String a, String b) {
        String[] pa = a == null ? new String[0] : a.trim().split("\\.");
        String[] pb = b == null ? new String[0] : b.trim().split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            long x = versionPart(i < pa.length ? pa[i] : "0");
            long y = versionPart(i < pb.length ? pb[i] : "0");
            if (x != y) return Long.compare(x, y);
        }
        return 0;
    }

    private static long versionPart(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0L;
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean shouldSign = signService.isEnabled()
                && path.startsWith("/api/v1/client/")
                // /pubkey 是引导接口：客户端还没公钥，不可能签名（可信度靠 TLS + SPKI pin）
                && !path.startsWith("/api/v1/client/pubkey")
                && !"OPTIONS".equalsIgnoreCase(request.getMethod());

        if (!shouldSign) {
            chain.doFilter(request, response);
            return;
        }

        CachedBodyRequestWrapper cached = new CachedBodyRequestWrapper(request);
        // 载荷加密层：带 X-Np-Enc 时先解密，后续验签/业务都看明文
        if (envelopeService.looksEncrypted(cached.getHeader("X-Np-Enc"))) {
            try {
                byte[] plain = envelopeService.open(cached.getBody(),
                        cached.getHeader("X-Np-Hwid"), cached.getHeader("X-Np-Ts"));
                cached = CachedBodyRequestWrapper.of(request, plain);
            } catch (BusinessException ex) {
                // 同下面验签分支：过滤器异常不会被 @RestControllerAdvice 捕获
                writeSignedJson(request, response, ex.getStatus(), ex.getMessage(),
                        ex instanceof ApiCodeException ac ? ac.getCode() : null);
                return;
            }
        }

        String hwid = cached.getHeader("X-Np-Hwid");
        String nonce = cached.getHeader("X-Np-Nonce");
        // X-Np-Proto: 2 起请求/响应签名绑定 hwid、客户端哈希与 method/path；
        // 3 = 再加设备密钥签名（X-Np-Device-Pubkey / X-Np-Device-Sig）与会话绑定。
        final String protoHeader = cached.getHeader("X-Np-Proto");
        final boolean proto3 = "3".equals(protoHeader);
        final boolean proto2 = proto3 || "2".equals(protoHeader);

        try {
            signService.verify(
                    cached.getMethod(),
                    path,
                    cached.getHeader("X-Np-Ts"),
                    cached.getHeader("X-Np-Seq"),
                    nonce,
                    hwid,
                    cached.getHeader("X-Np-Client-Sha256"),
                    cached.getHeader("X-Np-Sig"),
                    cached.getBody(),
                    proto2);

            // proto3：设备 Ed25519 签名 + 会话公钥绑定
            if (proto3) {
                verifyDevice(cached, path, nonce, hwid);
            }

            // /version 提供升级元数据；旧版哈希未登记时仍须允许查询更新。
            // 请求签名和响应签名保持原有校验，仅跳过此接口的 exe 哈希匹配。
            if (accessSettings.clientHashEnforce()) {
                if (!"/api/v1/client/version".equals(path)
                        && !isKnownClientHash(cached.getHeader("X-Np-Client-Sha256"))) {
                    throw new ApiCodeException("client_hash_bad", "客户端程序哈希未在发布表中登记", 401);
                }
            } else {
                hashEnforcementWasEnabled = false;
            }

            if (NONCE_PATHS.contains(path)) {
                challengeService.consume(nonce, hwid);
            }
        } catch (BusinessException ex) {
            // 过滤器在 DispatcherServlet 之前执行，@RestControllerAdvice 抓不到这里的异常：
            // 必须自己写响应，否则会变成 Spring 默认的 500 JSON。
            // 错误响应也签名：客户端只采信已验签的失败码。
            writeSignedJson(request, response, ex.getStatus(), ex.getMessage(),
                    ex instanceof ApiCodeException ac ? ac.getCode() : null);
            return;
        }

        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
        chain.doFilter(cached, wrapped);

        if (signService.isResponseEnabled()) {
            byte[] body = wrapped.getContentAsByteArray();
            long ts = Instant.now().getEpochSecond();
            String signature = signService.signResponse(request.getMethod(), path, ts, nonce, body, proto2);
            if (signature != null) {
                wrapped.setHeader("X-Np-Ts", String.valueOf(ts));
                wrapped.setHeader("X-Np-Sign", signature);
            }
        }
        wrapped.copyBodyToResponse();
    }

    /** proto3 设备签名校验：签名覆盖 v2 canonical；会话/登录请求还核对绑定的公钥。 */
    private void verifyDevice(CachedBodyRequestWrapper cached, String path, String nonce, String hwid) {
        String pub = trim(cached.getHeader("X-Np-Device-Pubkey"));
        String sig = trim(cached.getHeader("X-Np-Device-Sig"));
        if (pub.isEmpty() || sig.isEmpty()) {
            throw new ApiCodeException("device_sig_missing", "缺少设备签名", 401);
        }
        String ts = trim(cached.getHeader("X-Np-Ts"));
        String seq = trim(cached.getHeader("X-Np-Seq"));
        String csha = trim(cached.getHeader("X-Np-Client-Sha256"));
        String message = signService.canonical2(cached.getMethod(), path, ts, seq,
                nonce == null ? "" : nonce.trim(), hwid == null ? "" : hwid.trim(),
                csha, signService.sha256Hex(cached.getBody()));
        if (!signService.verifyDeviceSignature(pub, message, sig)) {
            throw new ApiCodeException("device_sig_bad", "设备签名无效", 401);
        }
        String body = new String(cached.getBody() == null ? new byte[0] : cached.getBody(),
                StandardCharsets.UTF_8);
        // 登录：body 里的设备公钥必须等于签名头里的公钥（服务端据此把公钥绑定到会话）
        if ("/api/v1/client/login".equals(path)) {
            String bodyPub = jsonStringField(body, "device_pubkey");
            if (bodyPub == null || !bodyPub.trim().equals(pub)) {
                throw new ApiCodeException("device_key_bad", "登录缺少匹配的设备公钥", 401);
            }
        }
        // 带 session_id 的请求：会话绑定的公钥必须与本次签名公钥一致
        String sid = jsonStringField(body, "session_id");
        if (sid != null && !sid.isBlank() && sessionMapper != null) {
            ClientSession session = sessionMapper.selectOne(new LambdaQueryWrapper<ClientSession>()
                    .eq(ClientSession::getSessionId, sid).last("LIMIT 1"));
            if (session != null) {
                String bound = session.getDevicePubkey();
                if (bound != null && !bound.isBlank() && !bound.equals(pub)) {
                    throw new ApiCodeException("device_key_mismatch", "设备公钥与会话不匹配", 401);
                }
            }
        }
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    /** 极简 JSON 字符串字段提取（proto3 只取 device_pubkey / session_id，值不含转义引号）。 */
    private static String jsonStringField(String body, String key) {
        if (body == null || body.isEmpty()) return null;
        String pat = "\"" + key + "\"";
        int k = body.indexOf(pat);
        if (k < 0) return null;
        int c = body.indexOf(':', k + pat.length());
        if (c < 0) return null;
        int q = body.indexOf('"', c + 1);
        if (q < 0) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = q + 1; i < body.length(); i++) {
            char ch = body.charAt(i);
            if (ch == '\\' && i + 1 < body.length()) {
                sb.append(body.charAt(++i));
                continue;
            }
            if (ch == '"') break;
            sb.append(ch);
        }
        return sb.toString();
    }

    private void writeSignedJson(HttpServletRequest request, HttpServletResponse response,
                                 int status, String message, String code) throws IOException {
        String body = code == null || code.isBlank()
                ? "{\"error\":" + quote(message) + "}"
                : "{\"error\":" + quote(message) + ",\"code\":" + quote(code) + "}";
        response.setStatus(status);
        response.setContentType("application/json; charset=utf-8");
        String nonce = request.getHeader("X-Np-Nonce");
        String proto = request.getHeader("X-Np-Proto");
        boolean proto2 = "2".equals(proto) || "3".equals(proto);
        long ts = Instant.now().getEpochSecond();
        String signature = signService.signResponse(request.getMethod(), request.getRequestURI(),
                ts, nonce == null ? "" : nonce, body.getBytes(StandardCharsets.UTF_8), proto2);
        if (signature != null) {
            response.setHeader("X-Np-Ts", String.valueOf(ts));
            response.setHeader("X-Np-Sign", signature);
        }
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
