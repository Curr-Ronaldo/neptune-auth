package com.neptune.auth.controller;

import com.neptune.auth.service.KernelLayoutService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 客户端内核布局查询（无需登录；走现有 /api/v1/client/** 请求/响应签名）。
 * GET /api/v1/client/kernel-layout?guid=<32hex>&age=<n>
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
}
