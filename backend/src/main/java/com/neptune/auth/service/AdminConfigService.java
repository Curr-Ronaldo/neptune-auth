package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AdminCompensation;
import com.neptune.auth.domain.entity.AdminNotice;
import com.neptune.auth.domain.entity.RiskAlert;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.AdminCompensationMapper;
import com.neptune.auth.mapper.AdminNoticeMapper;
import com.neptune.auth.mapper.RiskAlertMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端：系统设置、公告推送、风控预警、补偿发放。
 */
@Service
public class AdminConfigService {

    private final SystemSettingMapper settingMapper;
    private final AdminNoticeMapper noticeMapper;
    private final RiskAlertMapper riskMapper;
    private final AdminCompensationMapper compMapper;
    private final SecuritySettings securitySettings;

    public AdminConfigService(SystemSettingMapper settingMapper,
                              AdminNoticeMapper noticeMapper,
                              RiskAlertMapper riskMapper,
                              AdminCompensationMapper compMapper,
                              SecuritySettings securitySettings) {
        this.settingMapper = settingMapper;
        this.noticeMapper = noticeMapper;
        this.riskMapper = riskMapper;
        this.compMapper = compMapper;
        this.securitySettings = securitySettings;
    }

    // ══ 系统设置 ══════════════════════════════════════════════════

    public Map<String, Object> settings() {
        List<SystemSetting> all = settingMapper.selectList(
                new LambdaQueryWrapper<SystemSetting>().orderByAsc(SystemSetting::getId));
        Map<String, Object> values = new LinkedHashMap<>();
        List<Map<String, Object>> meta = new ArrayList<>();
        for (SystemSetting s : all) {
            values.put(s.getKeyName(), s.getKeyValue());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", s.getKeyName());
            m.put("label", s.getLabel());
            meta.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("values", values);
        out.put("meta", meta);
        return out;
    }

    public Map<String, Object> saveSettings(Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            throw new BusinessException("没有要保存的设置项");
        }
        boolean securityTouched = values.keySet().stream().anyMatch(k -> k != null && k.startsWith("security_"));
        if (values.keySet().stream().anyMatch(ProfileLeaseService::isLeaseSetting)) {
            ProfileLeaseService.validateSettings(
                    incomingOrExisting(values, ProfileLeaseService.KEY_IMAGE_TIMESTAMP),
                    incomingOrExisting(values, ProfileLeaseService.KEY_IMAGE_SIZE),
                    incomingOrExisting(values, ProfileLeaseService.KEY_U_WORLD));
        }
        int saved = 0;
        for (Map.Entry<String, Object> e : values.entrySet()) {
            if ("security_client_hash_enforce".equals(e.getKey())) {
                String value = e.getValue() == null ? "" : String.valueOf(e.getValue()).trim();
                if (!value.matches("(?i:true|false|0|1)")) {
                    throw new BusinessException("客户端哈希校验开关必须为 true/false 或 0/1");
                }
            } else if (e.getKey() != null && e.getKey().startsWith("auth_")) {
                ClientAccessSettings.validate(e.getKey(), e.getValue());
            } else if (ProfileLeaseService.isLeaseSetting(e.getKey())) {
                ProfileLeaseService.validateSetting(e.getKey(), e.getValue());
            }
            SystemSetting s = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                    .eq(SystemSetting::getKeyName, e.getKey()));
            if (s == null) {
                s = new SystemSetting();
                s.setKeyName(e.getKey());
                s.setLabel(e.getKey());
                s.setKeyValue(e.getValue() == null ? null : String.valueOf(e.getValue()));
                settingMapper.insert(s);
            } else {
                s.setKeyValue(e.getValue() == null ? null : String.valueOf(e.getValue()));
                settingMapper.updateById(s);
            }
            saved++;
        }
        if (securityTouched) {
            securitySettings.invalidate();
        }
        return Map.of("ok", true, "saved", saved);
    }

    private String incomingOrExisting(Map<String, Object> values, String key) {
        if (values.containsKey(key)) {
            Object value = values.get(key);
            return value == null ? null : String.valueOf(value);
        }
        return settingValue(key);
    }

    private String settingValue(String key) {
        SystemSetting s = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKeyName, key));
        return s == null ? null : s.getKeyValue();
    }

    /** 已下线/历史设置项的中文名，审计日志里找不到 label 时用 */
    private static final Map<String, String> SETTING_FALLBACK = Map.of(
            "security_login_rate", "登录安全限流",
            "auth_heartbeat_interval", "心跳间隔",
            "auth_session_ttl", "会话有效期",
            "auth_bind_ip", "绑定 IP 校验",
            "profile_lease_image_timestamp", "Profile 租约-游戏镜像时间戳",
            "profile_lease_image_size", "Profile 租约-游戏镜像大小",
            "profile_lease_u_world", "Profile 租约-UWorld 偏移");

    /** 把设置项 key 翻译成中文名（审计日志用），找不到时回退 key 本身 */
    public String describeSettingKeys(java.util.Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return "";
        List<String> out = new ArrayList<>();
        for (String k : keys) {
            SystemSetting s = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                    .eq(SystemSetting::getKeyName, k));
            String label = s != null ? s.getLabel() : null;
            if (label == null || label.isBlank()) label = SETTING_FALLBACK.get(k);
            out.add(label != null && !label.isBlank() ? label : k);
        }
        return String.join("、", out);
    }

    // ══ 公告与推送 ════════════════════════════════════════════════

    public Map<String, Object> notices(int limit) {
        List<AdminNotice> all = noticeMapper.selectList(
                new LambdaQueryWrapper<AdminNotice>()
                        .orderByDesc(AdminNotice::getId)
                        .last("LIMIT " + Math.max(1, limit)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminNotice n : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.getId());
            m.put("title", n.getTitle());
            m.put("content", n.getContent());
            m.put("target", n.getTarget());
            m.put("priority", n.getPriority());
            m.put("enabled", n.getEnabled());
            m.put("admin_name", n.getAdminName());
            m.put("create_time", n.getCreateTime());
            items.add(m);
        }
        return Map.of("items", items);
    }

    public Map<String, Object> publishNotice(String title, String content, String target,
                                             String priority, Long adminId, String adminName) {
        if (title == null || title.isBlank()) throw new BusinessException("请填写公告标题");
        if (content == null || content.isBlank()) throw new BusinessException("请填写公告内容");

        AdminNotice n = new AdminNotice();
        n.setTitle(title.trim());
        n.setContent(content.trim());
        n.setTarget(target == null || target.isBlank() ? "agent" : target);
        n.setPriority(priority == null || priority.isBlank() ? "normal" : priority);
        n.setEnabled(1);
        n.setAdminId(adminId);
        n.setAdminName(adminName);
        noticeMapper.insert(n);

        return Map.of("ok", true, "id", n.getId());
    }

    public Map<String, Object> deleteNotice(Long id) {
        noticeMapper.deleteById(id);
        return Map.of("ok", true);
    }

    /** 客户端 / 代理端拉取有效公告 */
    public Map<String, Object> activeNotices(String target) {
        List<AdminNotice> all = noticeMapper.selectList(new LambdaQueryWrapper<AdminNotice>()
                .eq(AdminNotice::getEnabled, 1)
                .and(w -> w.eq(AdminNotice::getTarget, target)
                        .or().eq(AdminNotice::getTarget, "both"))
                .orderByDesc(AdminNotice::getId)
                .last("LIMIT 10"));
        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminNotice n : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.getId());
            m.put("title", n.getTitle());
            m.put("content", n.getContent());
            m.put("priority", n.getPriority());
            m.put("create_time", n.getCreateTime());
            items.add(m);
        }
        return Map.of("items", items);
    }

    // ══ 风控预警 ══════════════════════════════════════════════════

    public Map<String, Object> riskAlerts(int page, int pageSize, Boolean handled) {
        LambdaQueryWrapper<RiskAlert> qw = new LambdaQueryWrapper<>();
        if (handled != null) {
            qw.eq(RiskAlert::getHandled, handled ? 1 : 0);
        }
        qw.orderByDesc(RiskAlert::getId);

        var p = riskMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);

        List<Map<String, Object>> items = new ArrayList<>();
        for (RiskAlert r : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("rule", r.getRule());
            m.put("level", r.getLevel());
            m.put("subject", r.getSubject());
            m.put("detail", r.getDetail());
            m.put("handled", r.getHandled());
            m.put("handled_at", r.getHandledAt());
            m.put("create_time", r.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /** 标记已处理 / 忽略 */
    public Map<String, Object> handleRisk(Long id, Long adminId) {
        RiskAlert r = riskMapper.selectById(id);
        if (r == null) throw new BusinessException("预警不存在", 404);
        r.setHandled(1);
        r.setHandledBy(adminId);
        r.setHandledAt(java.time.LocalDateTime.now());
        riskMapper.updateById(r);
        return Map.of("ok", true);
    }

    /** 新建一条预警（供规则引擎调用） */
    public void raiseRisk(String rule, String level, String subject, String detail) {
        try {
            RiskAlert r = new RiskAlert();
            r.setRule(rule);
            r.setLevel(level);
            r.setSubject(subject);
            r.setDetail(detail);
            r.setHandled(0);
            riskMapper.insert(r);
        } catch (Exception ignored) {
            // 预警写入失败不影响主流程
        }
    }

    // ══ 补偿发放 ══════════════════════════════════════════════════

    public Map<String, Object> compensations(int limit) {
        List<AdminCompensation> all = compMapper.selectList(
                new LambdaQueryWrapper<AdminCompensation>()
                        .orderByDesc(AdminCompensation::getId)
                        .last("LIMIT " + Math.max(1, limit)));
        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminCompensation c : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("type", c.getType());
            m.put("target", c.getTarget());
            m.put("amount", c.getAmount());
            m.put("days", c.getDays());
            m.put("reason", c.getReason());
            m.put("admin_name", c.getAdminName());
            m.put("create_time", c.getCreateTime());
            items.add(m);
        }
        return Map.of("items", items);
    }

    /** 记录一笔补偿 */
    public void logCompensation(String type, String target, BigDecimal amount, Integer days,
                                String reason, Long adminId, String adminName) {
        AdminCompensation c = new AdminCompensation();
        c.setType(type);
        c.setTarget(target);
        c.setAmount(amount);
        c.setDays(days);
        c.setReason(reason);
        c.setAdminId(adminId);
        c.setAdminName(adminName);
        compMapper.insert(c);
    }
}
