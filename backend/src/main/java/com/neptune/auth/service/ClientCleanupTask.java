package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.ClientDevice;
import com.neptune.auth.domain.entity.ClientPinReport;
import com.neptune.auth.mapper.ClientDeviceMapper;
import com.neptune.auth.mapper.ClientPinReportMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 定期清理历史流水（每天 04:10）。
 *
 * 只清"统计/记忆"类数据，**不碰任何授权状态**：
 *   client_device      —— 超过 N 天没出现过的设备行（真正的绑定在 client_user.machine_code）
 *   client_pin_report  —— 超过 N 天的证书 pin 上报（每次握手一条，不清会撑爆）
 *   client_session     —— 过期超过 N 小时且仍留在表里的会话（ClientSecurityService.cleanup 原本没被调度过）
 *
 * 审计类（client_login_log / client_card_log / agent_redeem_order / agent_log）一律不删。
 */
@Component
public class ClientCleanupTask {

    private static final Logger log = LoggerFactory.getLogger(ClientCleanupTask.class);

    private final ClientDeviceMapper deviceMapper;
    private final ClientPinReportMapper pinMapper;
    private final ClientSecurityService security;

    private final int deviceDays;
    private final int pinReportDays;
    private final int sessionGraceHours;

    public ClientCleanupTask(ClientDeviceMapper deviceMapper,
                             ClientPinReportMapper pinMapper,
                             ClientSecurityService security,
                             @Value("${neptune.auth.retention.device-days:90}") int deviceDays,
                             @Value("${neptune.auth.retention.pin-report-days:90}") int pinReportDays,
                             @Value("${neptune.auth.retention.session-grace-hours:24}") int sessionGraceHours) {
        this.deviceMapper = deviceMapper;
        this.pinMapper = pinMapper;
        this.security = security;
        this.deviceDays = Math.max(1, deviceDays);
        this.pinReportDays = Math.max(1, pinReportDays);
        this.sessionGraceHours = Math.max(1, sessionGraceHours);
    }

    @Scheduled(cron = "${neptune.auth.retention.cron:0 10 4 * * *}")
    public void run() {
        LocalDateTime now = LocalDateTime.now();
        try {
            int devices = deviceMapper.delete(new LambdaQueryWrapper<ClientDevice>()
                    .lt(ClientDevice::getLastSeen, now.minusDays(deviceDays)));
            int pins = pinMapper.delete(new LambdaQueryWrapper<ClientPinReport>()
                    .lt(ClientPinReport::getCreateTime, now.minusDays(pinReportDays)));
            int sessions = security.cleanupOlderThan(now.minusHours(sessionGraceHours));

            if (devices > 0 || pins > 0 || sessions > 0) {
                log.info("清理完成：设备 {} 行（>{}天）、pin 上报 {} 行（>{}天）、过期会话 {} 行（>{}小时）",
                        devices, deviceDays, pins, pinReportDays, sessions, sessionGraceHours);
            }
        } catch (Exception e) {
            log.warn("清理任务失败（不影响业务）", e);
        }
    }
}
