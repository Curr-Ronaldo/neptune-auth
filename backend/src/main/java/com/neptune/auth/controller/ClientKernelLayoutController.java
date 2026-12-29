package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;
import com.neptune.auth.service.KernelLayoutService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 客户端内核布局查询/上传（无需登录；走现有 /api/v1/client/** 请求/响应签名）。
 * GET  /api/v1/client/kernel-layout?guid=<32hex>&age=<n>
 * POST /api/v1/client/kernel-layout  自动适配成功后上传布局，只插入不覆盖
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientKernelLayoutController {

    private final KernelLayoutService service;

    public ClientKernelLayoutController(KernelLayoutService service) {
        this.service = service;
    }

    @GetMapping("/kernel-layout")
    public Map<String, Object> lookup(@RequestParam String guid, @RequestParam int age) {
        return service.lookup(guid, age);
    }

    @PostMapping("/kernel-layout")
    public Map<String, Object> upload(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        String hwid = request.getHeader("X-Np-Hwid");
        return service.uploadFromClient(body, hwid, ClientIpUtils.ipv4(request));
    }
}
