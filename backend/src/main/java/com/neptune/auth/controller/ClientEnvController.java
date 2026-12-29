package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;
import com.neptune.auth.service.ClientEnvGuardService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 客户端：环境检测策略下发 + 证据上报。
 * 走现有 /api/v1/client/** 请求 HMAC 签名与响应 Ed25519 签名（ClientSignFilter）。
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientEnvController {

    private final ClientEnvGuardService service;

    public ClientEnvController(ClientEnvGuardService service) {
        this.service = service;
    }

    /** GET /api/v1/client/env-policy：规则串 + 本机是否白名单（hwid 取签名头 X-Np-Hwid） */
    @GetMapping("/env-policy")
    public Map<String, Object> policy(HttpServletRequest request) {
        return service.policyPayload(request.getHeader("X-Np-Hwid"));
    }

    /**
     * POST /api/v1/client/env-report
     * body: { session_id, hwid, items:"[...]", deleted:"[...]", self_sha256, proof }
     */
    @PostMapping("/env-report")
    public Map<String, Object> report(@RequestBody(required = false) Map<String, Object> body,
                                      HttpServletRequest request) {
        String sessionId = body == null ? null : str(body.get("session_id"));
        String hwid = body == null ? null : str(body.get("hwid"));
        String items = body == null ? null : str(body.get("items"));
        String deleted = body == null ? null : str(body.get("deleted"));
        String selfSha256 = body == null ? null : str(body.get("self_sha256"));
        String proof = body == null ? null : str(body.get("proof"));
        return service.report(sessionId, hwid, items, deleted, selfSha256, proof,
                ClientIpUtils.ipv4(request));
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
