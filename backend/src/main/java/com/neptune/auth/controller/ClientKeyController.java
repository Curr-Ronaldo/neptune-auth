package com.neptune.auth.controller;

import com.neptune.auth.service.ApiEnvelopeService;
import com.neptune.auth.service.ApiSignService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端引导接口：取服务端公钥与加密/签名参数。
 *
 * 这个接口本身不验签（客户端还没拿到公钥，属于 TOFU）——
 * 它的可信度依赖 **TLS + SPKI pin**：pin 命中说明对端是真服务器，公钥才可信。
 *
 * GET /api/v1/client/pubkey
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientKeyController {

    private final ApiSignService signService;
    private final ApiEnvelopeService envelopeService;

    public ClientKeyController(ApiSignService signService, ApiEnvelopeService envelopeService) {
        this.signService = signService;
        this.envelopeService = envelopeService;
    }

    @GetMapping("/pubkey")
    public Map<String, Object> pubkey() {
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("key_id", signService.getKeyId());
        key.put("algorithm", signService.getAlgorithm());
        // SPKI(base64)：C#/C++ 用 CNG 直接导入；ECDSA 签名是 r||s 64 字节
        key.put("public_key_spki", signService.getPublicKeySpki());
        key.put("public_key_hex", signService.getPublicKeyHex());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keys", List.of(key));
        out.put("sign_response", signService.isResponseEnabled());
        out.put("envelope", envelopeService.isEnabled());
        out.put("envelope_note", "iv/ct/tag；key=SHA256(secret|hwid|ts)，mac=SHA256(key|mac)");
        return out;
    }
}
