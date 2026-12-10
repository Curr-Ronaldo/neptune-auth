package com.neptune.auth.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.ClientDevice;
import com.neptune.auth.domain.entity.ClientPinReport;
import com.neptune.auth.mapper.ClientDeviceMapper;
import com.neptune.auth.mapper.ClientPinReportMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 作者端：设备指纹与证书 pin 上报的只读视图（P0-1 配套）。
 *
 * GET /api/v1/admin/client-devices   设备指纹列表（可按账号 / 指纹 / IP 搜）
 * GET /api/v1/admin/pin-reports      pin 上报列表（result=ok/unpinned/chain_fail）
 * GET /api/v1/admin/pin-summary      pin 集合摘要分布 —— 证书轮换时用来看"还有多少老客户端"
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminClientDeviceController {

    private final ClientDeviceMapper deviceMapper;
    private final ClientPinReportMapper pinMapper;
    private final com.neptune.auth.service.ClientTrustService trustService;
    private final com.neptune.auth.service.ClientCleanupTask cleanupTask;

    public AdminClientDeviceController(ClientDeviceMapper deviceMapper,
                                       ClientPinReportMapper pinMapper,
                                       com.neptune.auth.service.ClientTrustService trustService,
                                       com.neptune.auth.service.ClientCleanupTask cleanupTask) {
        this.deviceMapper = deviceMapper;
        this.pinMapper = pinMapper;
        this.trustService = trustService;
        this.cleanupTask = cleanupTask;
    }

    /** 信任分上报列表（可按账号 / 分数上限筛） */
    @GetMapping("/trust-logs")
    public Map<String, Object> trustLogs(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                          @RequestParam(name = "user_id", required = false) Long userId,
                                          @RequestParam(name = "max_score", required = false) Integer maxScore) {
        return trustService.list(page, pageSize, userId, maxScore);
    }

    @GetMapping("/client-devices")
    public Map<String, Object> devices(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) String status) {
        LambdaQueryWrapper<ClientDevice> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(ClientDevice::getFingerprint, k)
                    .or().like(ClientDevice::getIp, k)
                    .or().eq(ClientDevice::getUserId, k.matches("\\d+") ? Long.parseLong(k) : -1L));
        }
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            qw.eq(ClientDevice::getStatus, status);
        }
        qw.orderByDesc(ClientDevice::getLastSeen);

        Page<ClientDevice> p = deviceMapper.selectPage(new Page<>(page, Math.max(1, pageSize)), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientDevice d : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getId());
            m.put("user_id", d.getUserId());
            m.put("fingerprint", d.getFingerprint());
            m.put("components", d.getComponents());
            m.put("status", d.getStatus());
            m.put("ip", d.getIp());
            m.put("first_seen", d.getFirstSeen());
            m.put("last_seen", d.getLastSeen());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        return out;
    }

    @GetMapping("/pin-reports")
    public Map<String, Object> pinReports(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                          @RequestParam(required = false) String result) {
        LambdaQueryWrapper<ClientPinReport> qw = new LambdaQueryWrapper<>();
        if (result != null && !result.isBlank() && !"all".equals(result)) {
            qw.eq(ClientPinReport::getResult, result);
        }
        qw.orderByDesc(ClientPinReport::getId);

        Page<ClientPinReport> p = pinMapper.selectPage(new Page<>(page, Math.max(1, pageSize)), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientPinReport r : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("user_id", r.getUserId());
            m.put("pin_set_hash", r.getPinSetHash());
            m.put("cert_spki", r.getCertSpki());
            m.put("result", r.getResult());
            m.put("ip", r.getIp());
            m.put("create_time", r.getCreateTime());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /** 手动触发一次清理（与每日 04:10 的定时任务同一份逻辑） */
    @org.springframework.web.bind.annotation.PostMapping("/maintenance/cleanup")
    public Map<String, Object> cleanupOnce() {
        cleanupTask.run();
        return Map.of("ok", true, "message", "清理任务已执行，结果见服务端日志");
    }

    /** pin 集合摘要分布：轮换时看"还有多少客户端在用旧 pin 集合" */
    @GetMapping("/pin-summary")
    public Map<String, Object> pinSummary(@RequestParam(defaultValue = "30") int days) {
        List<ClientPinReport> all = pinMapper.selectList(new LambdaQueryWrapper<ClientPinReport>()
                .ge(ClientPinReport::getCreateTime, java.time.LocalDateTime.now().minusDays(Math.max(1, days))));

        Map<String, Integer> byPin = new LinkedHashMap<>();
        Map<String, Integer> byResult = new LinkedHashMap<>();
        for (ClientPinReport r : all) {
            byPin.merge(r.getPinSetHash(), 1, Integer::sum);
            byResult.merge(r.getResult(), 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("total", all.size());
        out.put("by_pin_set", byPin);
        out.put("by_result", byResult);
        return out;
    }
}
