package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AdminAuditLog;
import com.neptune.auth.domain.entity.AgentLog;
import com.neptune.auth.domain.entity.BackupLog;
import com.neptune.auth.domain.entity.ClientCardLog;
import com.neptune.auth.domain.entity.ClientLoginLog;
import com.neptune.auth.domain.entity.ClientPinReport;
import com.neptune.auth.domain.entity.ClientTrustLog;
import com.neptune.auth.domain.entity.ClientUnbindLog;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.domain.entity.ReleaseLog;
import com.neptune.auth.domain.entity.RiskAlert;
import com.neptune.auth.mapper.AdminAuditLogMapper;
import com.neptune.auth.mapper.AgentLogMapper;
import com.neptune.auth.mapper.BackupLogMapper;
import com.neptune.auth.mapper.ClientCardLogMapper;
import com.neptune.auth.mapper.ClientLoginLogMapper;
import com.neptune.auth.mapper.ClientPinReportMapper;
import com.neptune.auth.mapper.ClientTrustLogMapper;
import com.neptune.auth.mapper.ClientUnbindLogMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import com.neptune.auth.mapper.ReleaseLogMapper;
import com.neptune.auth.mapper.RiskAlertMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 日志中心：把散落在各表里的日志统一成一种返回结构。
 *
 * 类型：
 *   system   系统日志（管理员审计 admin_audit_log）
 *   agent    代理日志（agent_log：制卡/折扣/余额/权限/解绑）
 *   card     卡密日志（client_card_log：充值/激活/设备/解绑）
 *   login    登录日志（client_login_log：客户端登录成败与设备）
 *   unbind   解绑日志（client_unbind_log：自助扣时长 / 代理免费）
 *   risk     风控日志（risk_alert）
 *   trust    信任分（client_trust_log）
 *   pricing  定价日志（platform_pricing_log）
 *   release  发布日志（release_log：自动更新 / 网盘）
 *   backup   备份日志（backup_log）
 *
 * 统一返回：{ type, items:[{...}], total, page, page_size }
 */
@Service
public class AdminLogCenterService {

    private final AdminAuditLogMapper auditMapper;
    private final AgentLogMapper agentLogMapper;
    private final ClientCardLogMapper cardLogMapper;
    private final ClientLoginLogMapper loginLogMapper;
    private final ClientUnbindLogMapper unbindLogMapper;
    private final RiskAlertMapper riskMapper;
    private final ClientTrustLogMapper trustMapper;
    private final PlatformPricingLogMapper pricingMapper;
    private final ReleaseLogMapper releaseMapper;
    private final BackupLogMapper backupMapper;
    private final ClientPinReportMapper pinMapper;

    public AdminLogCenterService(AdminAuditLogMapper auditMapper,
                                 AgentLogMapper agentLogMapper,
                                 ClientCardLogMapper cardLogMapper,
                                 ClientLoginLogMapper loginLogMapper,
                                 ClientUnbindLogMapper unbindLogMapper,
                                 RiskAlertMapper riskMapper,
                                 ClientTrustLogMapper trustMapper,
                                 PlatformPricingLogMapper pricingMapper,
                                 ReleaseLogMapper releaseMapper,
                                 BackupLogMapper backupMapper,
                                 ClientPinReportMapper pinMapper) {
        this.auditMapper = auditMapper;
        this.agentLogMapper = agentLogMapper;
        this.cardLogMapper = cardLogMapper;
        this.loginLogMapper = loginLogMapper;
        this.unbindLogMapper = unbindLogMapper;
        this.riskMapper = riskMapper;
        this.trustMapper = trustMapper;
        this.pricingMapper = pricingMapper;
        this.releaseMapper = releaseMapper;
        this.backupMapper = backupMapper;
        this.pinMapper = pinMapper;
    }

    /** 支持的日志类型（前端菜单用） */
    public List<Map<String, Object>> types() {
        return List.of(
                meta("system", "系统日志", "管理员的增删改与配置变更"),
                meta("agent", "代理日志", "代理制卡、折扣、余额、权限动作"),
                meta("card", "卡密日志", "终端充值、激活、设备与卡密操作"),
                meta("login", "登录日志", "终端登录成败、设备与 IP"),
                meta("unbind", "解绑日志", "自助解绑（扣时长）与代理解绑（免费）"),
                meta("risk", "风控日志", "设备异常、证书异常、信任分不足"),
                meta("trust", "信任分", "客户端上报的分散校验结果"),
                meta("pin", "证书 Pin", "客户端上报的证书公钥指纹与校验结果"),
                meta("pricing", "定价日志", "平台基准价调整记录"),
                meta("release", "发布日志", "自动更新 / 网盘 两条渠道的分发"),
                meta("backup", "备份日志", "数据库备份产物与结果")
        );
    }

    public Map<String, Object> page(String type, int page, int pageSize,
                                    String keyword, String result, Long userId) {
        int p = Math.max(1, page);
        int size = Math.min(200, Math.max(1, pageSize));
        String t = type == null ? "system" : type.trim();
        List<Map<String, Object>> items = new ArrayList<>();
        long total = 0;

        switch (t) {
            case "system" -> {
                LambdaQueryWrapper<AdminAuditLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(AdminAuditLog::getAction, keyword)
                            .or().like(AdminAuditLog::getTarget, keyword)
                            .or().like(AdminAuditLog::getAdminName, keyword));
                }
                qw.orderByDesc(AdminAuditLog::getId);
                Page<AdminAuditLog> pg = auditMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (AdminAuditLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("admin", l.getAdminName());
                    m.put("action", l.getAction());
                    m.put("target", l.getTarget());
                    m.put("before", l.getBeforeValue());
                    m.put("after", l.getAfterValue());
                    m.put("ip", l.getIp());
                    items.add(m);
                }
            }
            case "agent" -> {
                LambdaQueryWrapper<AgentLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(AgentLog::getAction, keyword)
                            .or().like(AgentLog::getMessage, keyword)
                            .or().like(AgentLog::getOperator, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(AgentLog::getLevel, result);
                }
                qw.orderByDesc(AgentLog::getId);
                Page<AgentLog> pg = agentLogMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (AgentLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("category", l.getCategory());
                    m.put("action", l.getAction());
                    m.put("level", l.getLevel());
                    m.put("operator", l.getOperator());
                    m.put("message", l.getMessage());
                    m.put("ip", l.getSourceIp());
                    items.add(m);
                }
            }
            case "card" -> {
                LambdaQueryWrapper<ClientCardLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(ClientCardLog::getCardCode, keyword)
                            .or().like(ClientCardLog::getUsername, keyword)
                            .or().like(ClientCardLog::getMachineCode, keyword)
                            .or().like(ClientCardLog::getIp, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(ClientCardLog::getResult, result);
                }
                qw.orderByDesc(ClientCardLog::getId);
                Page<ClientCardLog> pg = cardLogMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ClientCardLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("action", l.getAction());
                    m.put("source", l.getSource());
                    m.put("card_code", l.getCardCode());
                    m.put("username", l.getUsername());
                    m.put("ip", l.getIp());
                    m.put("machine_code", l.getMachineCode());
                    m.put("result", l.getResult());
                    m.put("detail", l.getDetail());
                    items.add(m);
                }
            }
            case "login" -> {
                LambdaQueryWrapper<ClientLoginLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(ClientLoginLog::getUsername, keyword)
                            .or().like(ClientLoginLog::getHwid, keyword)
                            .or().like(ClientLoginLog::getIp, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(ClientLoginLog::getResult, result);
                }
                qw.orderByDesc(ClientLoginLog::getId);
                Page<ClientLoginLog> pg = loginLogMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ClientLoginLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("username", l.getUsername());
                    m.put("hwid", l.getHwid());
                    m.put("ip", l.getIp());
                    m.put("result", l.getResult());
                    m.put("message", l.getMessage());
                    items.add(m);
                }
            }
            case "unbind" -> {
                LambdaQueryWrapper<ClientUnbindLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(ClientUnbindLog::getUsername, keyword)
                            .or().like(ClientUnbindLog::getHwid, keyword)
                            .or().like(ClientUnbindLog::getIp, keyword));
                }
                if (userId != null) {
                    qw.eq(ClientUnbindLog::getUserId, userId);
                }
                qw.orderByDesc(ClientUnbindLog::getId);
                Page<ClientUnbindLog> pg = unbindLogMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ClientUnbindLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("username", l.getUsername());
                    m.put("hwid", l.getHwid());
                    m.put("ip", l.getIp());
                    m.put("mode", l.getMode());
                    m.put("deduct_hours", l.getDeductHours());
                    m.put("result", l.getResult());
                    m.put("message", l.getMessage());
                    items.add(m);
                }
            }
            case "risk" -> {
                LambdaQueryWrapper<RiskAlert> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(RiskAlert::getRule, keyword)
                            .or().like(RiskAlert::getSubject, keyword)
                            .or().like(RiskAlert::getDetail, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(RiskAlert::getLevel, result);
                }
                qw.orderByDesc(RiskAlert::getId);
                Page<RiskAlert> pg = riskMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (RiskAlert l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("rule", l.getRule());
                    m.put("level", l.getLevel());
                    m.put("subject", l.getSubject());
                    m.put("detail", l.getDetail());
                    m.put("handled", l.getHandled());
                    items.add(m);
                }
            }
            case "trust" -> {
                LambdaQueryWrapper<ClientTrustLog> qw = new LambdaQueryWrapper<>();
                if (userId != null) {
                    qw.eq(ClientTrustLog::getUserId, userId);
                }
                qw.orderByDesc(ClientTrustLog::getId);
                Page<ClientTrustLog> pg = trustMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ClientTrustLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("user_id", l.getUserId());
                    m.put("score", l.getScore());
                    m.put("missing", l.getMissing());
                    m.put("items", l.getItems());
                    m.put("ip", l.getIp());
                    items.add(m);
                }
            }
            case "pricing" -> {
                LambdaQueryWrapper<PlatformPricingLog> qw = new LambdaQueryWrapper<>();
                qw.orderByDesc(PlatformPricingLog::getId);
                Page<PlatformPricingLog> pg = pricingMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (PlatformPricingLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("old_price", l.getOldPrice());
                    m.put("new_price", l.getNewPrice());
                    m.put("admin", l.getAdminName());
                    m.put("note", l.getNote());
                    m.put("effective_at", l.getEffectiveAt());
                    items.add(m);
                }
            }
            case "release" -> {
                LambdaQueryWrapper<ReleaseLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(ReleaseLog::getVersion, keyword)
                            .or().like(ReleaseLog::getFileName, keyword)
                            .or().like(ReleaseLog::getNote, keyword));
                }
                if (notBlank(result)) {
                    if ("auto".equals(result) || "netdisk".equals(result)) {
                        qw.eq(ReleaseLog::getChannel, result);
                    } else {
                        qw.eq(ReleaseLog::getResult, result);
                    }
                }
                qw.orderByDesc(ReleaseLog::getId);
                Page<ReleaseLog> pg = releaseMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ReleaseLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("version", l.getVersion());
                    m.put("channel", l.getChannel());
                    m.put("file_name", l.getFileName());
                    m.put("file_url", l.getFileUrl());
                    m.put("file_size", l.getFileSize());
                    m.put("result", l.getResult());
                    m.put("is_current", l.getIsCurrent());
                    m.put("note", l.getNote());
                    m.put("operator", l.getOperator());
                    items.add(m);
                }
            }
            case "pin" -> {
                LambdaQueryWrapper<ClientPinReport> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(ClientPinReport::getPinSetHash, keyword)
                            .or().like(ClientPinReport::getCertSpki, keyword)
                            .or().like(ClientPinReport::getIp, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(ClientPinReport::getResult, result);
                }
                qw.orderByDesc(ClientPinReport::getId);
                Page<ClientPinReport> pg = pinMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (ClientPinReport l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("user_id", l.getUserId());
                    m.put("pin_set_hash", l.getPinSetHash());
                    m.put("cert_spki", l.getCertSpki());
                    m.put("result", l.getResult());
                    m.put("ip", l.getIp());
                    items.add(m);
                }
            }
            case "backup" -> {
                LambdaQueryWrapper<BackupLog> qw = new LambdaQueryWrapper<>();
                if (notBlank(keyword)) {
                    qw.and(w -> w.like(BackupLog::getFileName, keyword)
                            .or().like(BackupLog::getMessage, keyword));
                }
                if (notBlank(result)) {
                    qw.eq(BackupLog::getResult, result);
                }
                qw.orderByDesc(BackupLog::getId);
                Page<BackupLog> pg = backupMapper.selectPage(new Page<>(p, size), qw);
                total = pg.getTotal();
                for (BackupLog l : pg.getRecords()) {
                    Map<String, Object> m = row(l.getCreateTime());
                    m.put("file_name", l.getFileName());
                    m.put("file_size", l.getFileSize());
                    m.put("mode", l.getMode());
                    m.put("result", l.getResult());
                    m.put("message", l.getMessage());
                    m.put("operator", l.getOperator());
                    items.add(m);
                }
            }
            default -> throw new BusinessException("未知的日志类型：" + type);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", t);
        out.put("items", items);
        out.put("total", total);
        out.put("page", p);
        out.put("page_size", size);
        return out;
    }

    /** 写入一条发布记录（供发布脚本或后续上传接口调用） */
    public Map<String, Object> recordRelease(String version, String channel, String fileName,
                                             String url, Long size, String result,
                                             String note, String operator) {
        if (!notBlank(version)) {
            throw new BusinessException("版本号不能为空");
        }
        ReleaseLog l = new ReleaseLog();
        l.setVersion(version.trim());
        l.setChannel("netdisk".equalsIgnoreCase(channel) ? "netdisk" : "auto");
        l.setFileName(fileName);
        l.setFileUrl(url);
        l.setFileSize(size == null ? 0L : size);
        l.setResult(notBlank(result) ? result : "ok");
        l.setNote(note);
        l.setOperator(operator);
        l.setIsCurrent(0);
        releaseMapper.insert(l);
        return Map.of("ok", true, "id", l.getId());
    }

    /** 把某个版本标记为当前线上版本（同渠道只留一条） */
    public Map<String, Object> setCurrent(Long id) {
        ReleaseLog target = releaseMapper.selectById(id);
        if (target == null) {
            throw new BusinessException("发布记录不存在", 404);
        }
        List<ReleaseLog> sameChannel = releaseMapper.selectList(new LambdaQueryWrapper<ReleaseLog>()
                .eq(ReleaseLog::getChannel, target.getChannel())
                .eq(ReleaseLog::getIsCurrent, 1));
        for (ReleaseLog r : sameChannel) {
            r.setIsCurrent(0);
            releaseMapper.updateById(r);
        }
        target.setIsCurrent(1);
        releaseMapper.updateById(target);
        return Map.of("ok", true);
    }

    private static Map<String, Object> row(LocalDateTime time) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", time);
        return m;
    }

    private static Map<String, Object> meta(String key, String name, String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("name", name);
        m.put("desc", desc);
        return m;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
