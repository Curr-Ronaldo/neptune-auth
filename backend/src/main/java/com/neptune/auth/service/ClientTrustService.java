package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientTrustLog;
import com.neptune.auth.mapper.ClientTrustLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端信任分：上报、落库、按分下发功能开关。
 *
 * 设计意图（P0-1 §6）：客户端把"哪些校验点通过"上报给服务端，
 * 服务端据此决定 features（自瞄/透视/地图）—— 分低只关功能、不立刻踢，
 * 让"补丁一处"的人拿不到立刻生效的反馈。
 */
@Service
public class ClientTrustService {

    private static final Logger log = LoggerFactory.getLogger(ClientTrustService.class);

    private final ClientTrustLogMapper mapper;
    private final ClientSecurityService security;
    private final ClientDeviceService deviceService;
    private final ObjectMapper json;
    private final int minScore;
    private final boolean enabled;

    public ClientTrustService(ClientTrustLogMapper mapper,
                              ClientSecurityService security,
                              ClientDeviceService deviceService,
                              ObjectMapper json,
                              @Value("${neptune.auth.trust.min-score:60}") int minScore,
                              @Value("${neptune.auth.trust.enabled:false}") boolean enabled) {
        this.mapper = mapper;
        this.security = security;
        this.deviceService = deviceService;
        this.json = json;
        this.minScore = minScore;
        this.enabled = enabled;
    }

    /** 按分数决定功能开关 */
    public Map<String, Object> featuresFor(int score) {
        Map<String, Object> f = new LinkedHashMap<>();
        boolean ok = score >= minScore;
        f.put("aimbot", ok);
        f.put("esp", ok);
        f.put("map", score >= Math.max(0, minScore - 40));
        return f;
    }

    /**
     * 客户端上报信任分。
     *
     * @param sessionId 会话（可空；有会话时才能绑定到 userId）
     * @param score     0~100
     * @param missing   缺失项（客户端给的数组）
     * @param items     明细 map
     */
    public Map<String, Object> report(String sessionId, int score, Object missing,
                                      Object items, String ip) {
        Long userId = null;
        if (sessionId != null && !sessionId.isBlank()) {
            ClientSession s = security.findBySessionId(sessionId);
            if (s != null) {
                userId = s.getUserId();
            }
        }

        ClientTrustLog row = new ClientTrustLog();
        row.setUserId(userId);
        row.setSessionId(sessionId);
        row.setScore(Math.max(0, Math.min(100, score)));
        row.setMissing(toJson(missing, 255));
        row.setItems(toJson(items, 512));
        row.setIp(ip);
        try {
            mapper.insert(row);
        } catch (Exception e) {
            log.warn("信任分入库失败 userId={}", userId, e);
        }

        if (score < minScore && userId != null) {
            deviceService.raiseDeviceRisk(userId, "trust_low",
                    "trust score=" + score + " missing=" + row.getMissing() + " ip=" + ip);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("min_score", minScore);
        out.put("features", featuresFor(row.getScore()));
        return out;
    }

    public Map<String, Object> list(int page, int pageSize, Long userId, Integer maxScore) {
        LambdaQueryWrapper<ClientTrustLog> qw = new LambdaQueryWrapper<>();
        if (userId != null) {
            qw.eq(ClientTrustLog::getUserId, userId);
        }
        if (maxScore != null) {
            qw.le(ClientTrustLog::getScore, maxScore);
        }
        qw.orderByDesc(ClientTrustLog::getId);

        Page<ClientTrustLog> p = mapper.selectPage(new Page<>(page, Math.max(1, pageSize)), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientTrustLog l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("user_id", l.getUserId());
            m.put("session_id", l.getSessionId());
            m.put("score", l.getScore());
            m.put("missing", l.getMissing());
            m.put("items", l.getItems());
            m.put("ip", l.getIp());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("min_score", minScore);
        return out;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int minScore() {
        return minScore;
    }

    private String toJson(Object v, int max) {
        if (v == null) {
            return null;
        }
        try {
            String s = v instanceof String str ? str : json.writeValueAsString(v);
            return s.length() > max ? s.substring(0, max) : s;
        } catch (Exception e) {
            return null;
        }
    }
}
