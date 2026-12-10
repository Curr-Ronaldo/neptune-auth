package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.ClientUnbindLog;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.ClientUnbindLogMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解绑设备（对齐 QPLib 的 QPUnBind 语义：换机器时把账号和卡从旧设备上放开）。
 *
 * 规则：
 * 1. 账号 + 密码校验
 * 2. 账号必须不在线（有未过期未踢的会话就拒绝，避免"解绑后旧机还能用"）
 * 3. 冷却期内不能重复解绑
 * 4. 配额用完要管理员手工重置（client_user.unbind_count 改小即可）
 *
 * 解绑动作：清 client_user.machine_code + 清该账号名下所有卡的 machine_code + 踢掉全部会话。
 * 不清卡就换不了机器 —— RedeemService 会拿卡上的机器码和新机器比对。
 */
@Service
public class ClientUnbindService {

    private final ClientUserMapper userMapper;
    private final AgentCardMapper cardMapper;
    private final ClientUnbindLogMapper unbindLogMapper;
    private final ClientSecurityService security;
    private final ClientCardLogService cardLog;
    private final ClientDeviceService deviceService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 允许的解绑次数（<0 表示不限） */
    private final int quota;
    /** 两次解绑之间的冷却小时数（<=0 表示不冷却） */
    private final int cooldownHours;

    public ClientUnbindService(ClientUserMapper userMapper,
                               AgentCardMapper cardMapper,
                               ClientUnbindLogMapper unbindLogMapper,
                               ClientSecurityService security,
                               ClientCardLogService cardLog,
                               ClientDeviceService deviceService,
                               @Value("${neptune.auth.unbind.quota:1}") int quota,
                               @Value("${neptune.auth.unbind.cooldown-hours:24}") int cooldownHours) {
        this.userMapper = userMapper;
        this.cardMapper = cardMapper;
        this.unbindLogMapper = unbindLogMapper;
        this.security = security;
        this.cardLog = cardLog;
        this.deviceService = deviceService;
        this.quota = quota;
        this.cooldownHours = cooldownHours;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> unbind(String username, String password, String ip) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("请输入账号和密码");
        }
        String name = username.trim();

        ClientUser user = userMapper.selectOne(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, name));
        if (user == null || !matches(password, user.getPassword())) {
            log(null, name, null, ip, "fail", "账号或密码错误");
            cardLog.log("unbind", "client", null, null, user == null ? null : user.getId(), name,
                    ip, null, null, null, "账号或密码错误", false);
            throw new BusinessException("账号或密码错误", 401);
        }

        if (user.getEnabled() == null || user.getEnabled() != 1 || "banned".equals(user.getStatus())) {
            String reason = user.getBanReason() == null || user.getBanReason().isBlank()
                    ? "账号已被封停" : user.getBanReason();
            log(user.getId(), name, user.getMachineCode(), ip, "fail", reason);
            throw new BusinessException(reason, 403);
        }

        // 在线就不能解绑：否则旧机器攥着还有效的会话继续用
        if (security.hasOnlineSession(user.getId())) {
            String msg = "账号还在线：请先关闭程序，等心跳超时后再试解绑";
            log(user.getId(), name, user.getMachineCode(), ip, "fail", msg);
            cardLog.log("unbind", "client", null, null, user.getId(), name,
                    ip, user.getMachineCode(), null, null, msg, false);
            throw new BusinessException(msg, 409);
        }

        LocalDateTime now = LocalDateTime.now();

        // 先判配额再判冷却：次数已经为 0 时，提示"还需要等 24 小时"是误导
        int used = user.getUnbindCount() == null ? 0 : user.getUnbindCount();
        if (quota >= 0 && used >= quota) {
            String msg = "解绑次数已用完，请联系管理员";
            log(user.getId(), name, user.getMachineCode(), ip, "fail", msg);
            throw new BusinessException(msg, 403);
        }

        if (cooldownHours > 0 && user.getLastUnbindTime() != null) {
            LocalDateTime allowAt = user.getLastUnbindTime().plusHours(cooldownHours);
            if (allowAt.isAfter(now)) {
                long hours = Duration.between(now, allowAt).toHours() + 1;
                String msg = "距上次解绑不足 " + cooldownHours + " 小时，还需 " + hours + " 小时";
                log(user.getId(), name, user.getMachineCode(), ip, "fail", msg);
                throw new BusinessException(msg, 409);
            }
        }

        String oldHwid = user.getMachineCode() == null ? "" : user.getMachineCode();

        user.setMachineCode("");
        user.setUnbindCount(used + 1);
        user.setLastUnbindTime(now);
        userMapper.updateById(user);

        // 卡上的机器码也要清，否则新机器 redeem 会报"已绑定其他机器"
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, user.getId()));
        int clearedCards = 0;
        for (AgentCard card : cards) {
            if (card.getMachineCode() != null && !card.getMachineCode().isEmpty()) {
                card.setMachineCode("");
                card.setUpdateBy("client");
                cardMapper.updateById(card);
                clearedCards++;
            }
        }

        security.kickUser(user.getId(), "解绑设备，需重新登录");
        int revokedDevices = deviceService.revokeAll(user.getId());

        String msg = "解绑成功，已释放 " + clearedCards + " 张卡";
        log(user.getId(), name, oldHwid, ip, "ok", msg);
        cardLog.log("unbind", "client", null, null, user.getId(), name,
                ip, oldHwid, null, null, msg, true);

        int left = quota < 0 ? -1 : Math.max(0, quota - used - 1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("unbind_left", left);
        out.put("cooldown_hours", Math.max(0, cooldownHours));
        out.put("old_machine_code", oldHwid);
        out.put("released_cards", clearedCards);
        out.put("revoked_devices", revokedDevices);
        return out;
    }

    private void log(Long userId, String username, String hwid, String ip,
                     String result, String message) {
        try {
            ClientUnbindLog l = new ClientUnbindLog();
            l.setUserId(userId == null ? 0L : userId);
            l.setUsername(username);
            l.setHwid(hwid);
            l.setIp(ip);
            l.setResult(result);
            l.setMessage(message == null || message.length() > 250
                    ? (message == null ? null : message.substring(0, 250)) : message);
            unbindLogMapper.insert(l);
        } catch (Exception ignored) {
            // 审计写不进去不影响业务
        }
    }

    private boolean matches(String raw, String hash) {
        if (raw == null || hash == null) {
            return false;
        }
        try {
            return encoder.matches(raw, hash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
