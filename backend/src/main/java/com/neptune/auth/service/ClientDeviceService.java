package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.domain.entity.ClientDevice;
import com.neptune.auth.mapper.ClientDeviceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 设备指纹：入库 + 模糊匹配。
 *
 * 客户端上传 5 项采集值（machine_guid / volume_serial / smbios_uuid / baseboard_serial / cpu_sig）
 * 与一个 64 位十六进制指纹。服务端只做归一化与比对，不自己采集（采集在 C++ 侧最自然）。
 *
 * 匹配规则（阈值可配）：
 *   fingerprint 相同                        → same
 *   5 项里命中 >= threshold（默认 3）       → fuzzy（换硬盘/网卡不至于把用户锁在门外）
 *   否则                                    → new
 */
@Service
public class ClientDeviceService {

    private static final Logger log = LoggerFactory.getLogger(ClientDeviceService.class);

    private final ClientDeviceMapper deviceMapper;
    private final com.neptune.auth.mapper.ClientPinReportMapper pinMapper;
    private final AdminConfigService adminConfig;
    private final ObjectMapper json;
    private final int matchThreshold;
    private final boolean enforce;
    private final boolean sameIpRebind;
    private final boolean sameIpSubnet;

    public ClientDeviceService(ClientDeviceMapper deviceMapper,
                               com.neptune.auth.mapper.ClientPinReportMapper pinMapper,
                               AdminConfigService adminConfig,
                               ObjectMapper json,
                               @Value("${neptune.auth.device.match-threshold:3}") int matchThreshold,
                               @Value("${neptune.auth.device.enforce:false}") boolean enforce,
                               @Value("${neptune.auth.device.same-ip-rebind:true}") boolean sameIpRebind,
                               @Value("${neptune.auth.device.same-ip-subnet:false}") boolean sameIpSubnet) {
        this.deviceMapper = deviceMapper;
        this.pinMapper = pinMapper;
        this.adminConfig = adminConfig;
        this.json = json;
        this.matchThreshold = Math.max(1, matchThreshold);
        this.enforce = enforce;
        this.sameIpRebind = sameIpRebind;
        this.sameIpSubnet = sameIpSubnet;
    }

    public boolean isEnforce() {
        return enforce;
    }

    /** 是否允许"同一网络下换机自动重绑" */
    public boolean isSameIpRebind() {
        return sameIpRebind;
    }

    /**
     * 两次请求是否同一网络。
     *
     * 默认按精确 IP 判（可配成 /24 网段）；空 IP 一律视为不同网络。
     */
    public boolean sameNetwork(String incomingIp, String lastIp) {
        if (incomingIp == null || lastIp == null) {
            return false;
        }
        String a = incomingIp.trim();
        String b = lastIp.trim();
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        if (a.equalsIgnoreCase(b)) {
            return true;
        }
        if (!sameIpSubnet) {
            return false;
        }
        return subnetOf(a).equals(subnetOf(b));
    }

    private static String subnetOf(String ip) {
        int dot = ip.lastIndexOf('.');
        return dot > 0 ? ip.substring(0, dot) : ip;
    }

    public record MatchResult(String verdict, int hits) {
    }

    /** 只判定，不入库 */
    public MatchResult match(Long userId, String fingerprint, Map<String, String> components) {
        if (userId == null || fingerprint == null || fingerprint.isBlank()) {
            return new MatchResult("new", 0);
        }
        List<ClientDevice> devices = deviceMapper.selectList(new LambdaQueryWrapper<ClientDevice>()
                .eq(ClientDevice::getUserId, userId)
                .eq(ClientDevice::getStatus, "active"));
        int best = 0;
        for (ClientDevice d : devices) {
            if (fingerprint.equalsIgnoreCase(d.getFingerprint())) {
                return new MatchResult("same", maxHits(components, d.getComponents()));
            }
            best = Math.max(best, maxHits(components, d.getComponents()));
        }
        if (components != null && !components.isEmpty() && best >= matchThreshold) {
            return new MatchResult("fuzzy", best);
        }
        return new MatchResult("new", best);
    }

    /** 记录/更新一条设备（同 user+fingerprint 只保留一行） */
    public void record(Long userId, String fingerprint, Map<String, String> components, String ip) {
        if (userId == null || fingerprint == null || fingerprint.isBlank()) {
            return;
        }
        try {
            ClientDevice exist = deviceMapper.selectOne(new LambdaQueryWrapper<ClientDevice>()
                    .eq(ClientDevice::getUserId, userId)
                    .eq(ClientDevice::getFingerprint, fingerprint));
            String compJson = toJson(components);
            if (exist == null) {
                ClientDevice d = new ClientDevice();
                d.setUserId(userId);
                d.setFingerprint(fingerprint.toUpperCase(Locale.ROOT));
                d.setComponents(compJson);
                d.setFirstSeen(LocalDateTime.now());
                d.setLastSeen(LocalDateTime.now());
                d.setIp(ip);
                d.setStatus("active");
                deviceMapper.insert(d);
            } else {
                exist.setLastSeen(LocalDateTime.now());
                exist.setIp(ip);
                exist.setStatus("active");
                if (compJson != null && !compJson.isBlank()) {
                    exist.setComponents(compJson);
                }
                deviceMapper.updateById(exist);
            }
        } catch (Exception e) {
            // 记录失败不阻断登录
            log.warn("设备指纹入库失败 userId={} fp={}", userId, fingerprint, e);
        }
    }

    /** 解绑：把该账号所有设备置 revoked（现有 unbind 流程调用） */
    public int revokeAll(Long userId) {
        if (userId == null) {
            return 0;
        }
        List<ClientDevice> devices = deviceMapper.selectList(new LambdaQueryWrapper<ClientDevice>()
                .eq(ClientDevice::getUserId, userId)
                .eq(ClientDevice::getStatus, "active"));
        for (ClientDevice d : devices) {
            d.setStatus("revoked");
            deviceMapper.updateById(d);
        }
        return devices.size();
    }

    /** 供管理端查看某账号的设备历史 */
    public Map<String, Object> devicesOf(Long userId) {
        List<ClientDevice> devices = deviceMapper.selectList(new LambdaQueryWrapper<ClientDevice>()
                .eq(ClientDevice::getUserId, userId)
                .orderByDesc(ClientDevice::getLastSeen));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", devices);
        out.put("total", devices.size());
        return out;
    }

    /**
     * 证书 pin 上报（客户端每次握手后调一次，可低频）。
     *
     * result：ok / unpinned / chain_fail
     * unpinned 在 soft fallback 下是"自己换了证书"，但要留痕 —— 轮换时看分布就知道还有多少老客户端。
     */
    public Map<String, Object> reportPin(Long userId, String pinSetHash, String certSpki,
                                         String result, String ip) {
        String r = result == null || result.isBlank() ? "ok" : result.trim();
        com.neptune.auth.domain.entity.ClientPinReport row = new com.neptune.auth.domain.entity.ClientPinReport();
        row.setUserId(userId);
        row.setPinSetHash(cut(pinSetHash == null ? "-" : pinSetHash.trim(), 16));
        row.setCertSpki(cut(certSpki == null ? "" : certSpki.trim(), 64));
        row.setResult(cut(r, 16));
        row.setIp(ip);
        pinMapper.insert(row);

        if ("chain_fail".equalsIgnoreCase(r)) {
            adminConfig.raiseRisk("cert_chain_fail", "high", subjectOf(userId),
                    "客户端报告证书链校验失败 ip=" + ip);
        } else if ("unpinned".equalsIgnoreCase(r)) {
            adminConfig.raiseRisk("cert_unpinned", "low", subjectOf(userId),
                    "客户端证书 SPKI 未命中 pin 集合 ip=" + ip);
        }
        return Map.of("ok", true);
    }

    /** 设备相关风控：换机放行 / 被拒都留痕 */
    public void raiseDeviceRisk(Long userId, String rule, String detail) {
        adminConfig.raiseRisk(rule, "device_mismatch".equals(rule) ? "medium" : "low",
                subjectOf(userId), detail);
    }

    /** subject 为空时不要写成字符串 "null" —— 管理端会显示成 null 很难看 */
    private static String subjectOf(Long userId) {
        return userId == null ? "" : String.valueOf(userId);
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    /** 两组 5 项组件里，有多少项"双方都非空且相等" */
    private int maxHits(Map<String, String> incoming, String storedJson) {
        if (incoming == null || incoming.isEmpty() || storedJson == null || storedJson.isBlank()) {
            return 0;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, String> stored = json.readValue(storedJson, Map.class);
            int hits = 0;
            for (Map.Entry<String, String> e : incoming.entrySet()) {
                String v = e.getValue() == null ? "" : e.getValue().trim();
                String s = stored.get(e.getKey());
                if (!v.isEmpty() && s != null && !s.isBlank() && s.trim().equalsIgnoreCase(v)) {
                    hits++;
                }
            }
            return hits;
        } catch (Exception e) {
            return 0;
        }
    }

    private String toJson(Map<String, String> components) {
        if (components == null || components.isEmpty()) {
            return null;
        }
        try {
            return json.writeValueAsString(components);
        } catch (Exception e) {
            return null;
        }
    }
}
