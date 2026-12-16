package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;
import com.neptune.auth.service.ClientIntegrityService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 客户端：运行库完整性策略下发 + 异常上报。
 * 走现有 /api/v1/client/** 请求 HMAC 签名与响应 Ed25519 签名（ClientSignFilter）。
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientIntegrityController {

    private final ClientIntegrityService service;

    public ClientIntegrityController(ClientIntegrityService service) {
        this.service = service;
    }

    /** GET /api/v1/client/integrity-policy：返回扁平策略串，客户端启动/心跳时拉取 */
    @GetMapping("/integrity-policy")
    public Map<String, Object> policy() {
        return service.policyPayload();
    }

    /**
     * POST /api/v1/client/integrity-report
     * body: { session_id, hwid, items:"[ {file, sha256, kind, detail} ]", proof }
     */
    @PostMapping("/integrity-report")
    public Map<String, Object> report(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        String sessionId = body == null ? null : str(body.get("session_id"));
        String hwid = body == null ? null : str(body.get("hwid"));
        String items = body == null ? null : str(body.get("items"));
        String proof = body == null ? null : str(body.get("proof"));
        return service.report(sessionId, hwid, items, proof, ClientIpUtils.ipv4(request));
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
