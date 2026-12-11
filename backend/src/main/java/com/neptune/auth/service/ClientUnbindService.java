package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.ClientUnbindLog;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.ClientUnbindLogMapper;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.SystemSettingMapper;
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
    private final SystemSettingMapper settingMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 允许的解绑次数（<0 表示不限） */
    private final int quota;
    /** 两次解绑之间的冷却小时数（<=0 表示不冷却） */
    private final int cooldownHours;
    /** 自助解绑扣除的授权小时数（<=0 表示不扣；代理解绑永远不扣） */
    private final int deductHours;

    /** 读 system_setting；读不到用默认值 */
    private String setting(String key, String fallback) {
        try {
            SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                    .eq(SystemSetting::getKeyName, key));
            if (row != null && row.getKeyValue() != null) {
                return row.getKeyValue().trim();
            }
        } catch (Exception ignored) {
            // 读不到就用默认值
        }
        return fallback;
    }

    /** 管理端开关：unbind_self_service = 1 才允许客户端自助解绑 */
    private boolean selfServiceEnabled() {
        return "1".equals(setting("unbind_self_service", "0"));
    }

    /** 自助解绑扣多久：优先用管理端配置，缺省回落到 yml */
    private int deductHoursNow() {
        String raw = setting("unbind_deduct_hours", String.valueOf(deductHours));
        try {
            return Math.max(0, Integer.parseInt(raw));
        } catch (NumberFormatException e) {
            return deductHours;
        }
    }

    public ClientUnbindService(ClientUserMapper userMapper,
                               AgentCardMapper cardMapper,
                               ClientUnbindLogMapper unbindLogMapper,
                               ClientSecurityService security,
                               ClientCardLogService cardLog,
                               ClientDeviceService deviceService,
                               SystemSettingMapper settingMapper,
                               @Value("${neptune.auth.unbind.quota:-1}") int quota,
                               @Value("${neptune.auth.unbind.cooldown-hours:0}") int cooldownHours,
                               @Value("${neptune.auth.unbind.self-deduct-hours:72}") int deductHours) {
        this.userMapper = userMapper;
        this.cardMapper = cardMapper;
        this.unbindLogMapper = unbindLogMapper;
        this.security = security;
        this.cardLog = cardLog;
        this.deviceService = deviceService;
        this.settingMapper = settingMapper;
        this.quota = quota;
        this.cooldownHours = cooldownHours;
        this.deductHours = Math.max(0, deductHours);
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

        // 管理端「允许自助解绑」关了就不许客户端自己解
        if (!selfServiceEnabled()) {
            String msg = "自助解绑已关闭，如需换机请联系管理员";
            log(user.getId(), name, user.getMachineCode(), ip, "fail", msg);
            cardLog.log("unbind", "client", null, null, user.getId(), name,
                    ip, user.getMachineCode(), null, null, msg, false);
            throw new BusinessException(msg, 403);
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

        // 自助解绑：扣除授权时长（对齐"解绑扣 72 小时"的规则）；代理/管理员解绑不走这里
        int deducted = 0;
        final int deductNow = deductHoursNow();   // 管理端「自助解绑扣时长」优先
        if (deductNow > 0) {
            deducted = deductAccountHours(user, now, deductNow);
        }
        userMapper.updateById(user);

        // 卡上的机器码也要清，否则新机器 redeem 会报"已绑定其他机器"
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, user.getId()));
        int clearedCards = 0;
        for (AgentCard card : cards) {
            boolean touched = false;
            if (card.getMachineCode() != null && !card.getMachineCode().isEmpty()) {
                card.setMachineCode("");
                touched = true;
                clearedCards++;
            }
            if (deducted > 0 && card.getExpireTime() != null) {
                LocalDateTime after = card.getExpireTime().minusHours(deducted);
                card.setExpireTime(after.isBefore(now) ? now : after);
                touched = true;
            }
            if (touched) {
                card.setUpdateBy("client");
                cardMapper.updateById(card);
            }
        }

        security.kickUser(user.getId(), "解绑设备，需重新登录");
        int revokedDevices = deviceService.revokeAll(user.getId());

        String msg = "解绑成功，已释放 " + clearedCards + " 张卡"
                + (deducted > 0 ? "，扣除 " + deducted + " 小时授权" : "");
        log(user.getId(), name, oldHwid, ip, "ok", msg, "self", deducted);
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
        out.put("deduct_hours", deducted);
        out.put("account_expire_at", user.getExpireTime());
        return out;
    }

    /**
     * 代理解绑（免费，不扣时长）：代理只能解绑自己名下的卡。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> unbindByAgent(Long cardId, Long agentId, String operator, String ip) {
        if (cardId == null) {
            throw new BusinessException("缺少卡密 ID");
        }
        AgentCard card = cardMapper.selectById(cardId);
        if (card == null) {
            throw new BusinessException("卡密不存在", 404);
        }
        if (agentId != null && !agentId.equals(card.getAgentId())) {
            throw new BusinessException("该卡密不属于当前代理", 403);
        }

        String oldHwid = card.getMachineCode() == null ? "" : card.getMachineCode();
        card.setMachineCode("");
        card.setUpdateBy("agent:" + (operator == null ? "-" : operator));
        cardMapper.updateById(card);

        Long userId = card.getUserId();
        long releasedCards = 0;
        int revokedDevices = 0;
        if (userId != null) {
            ClientUser user = userMapper.selectById(userId);
            if (user != null) {
                user.setMachineCode("");
                userMapper.updateById(user);
                List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                        .eq(AgentCard::getUserId, userId));
                for (AgentCard c : cards) {
                    if (c.getMachineCode() != null && !c.getMachineCode().isEmpty()) {
                        c.setMachineCode("");
                        c.setUpdateBy("agent:" + (operator == null ? "-" : operator));
                        cardMapper.updateById(c);
                        releasedCards++;
                    }
                }
                security.kickUser(userId, "代理解绑设备，需重新登录");
                revokedDevices = deviceService.revokeAll(userId);
                log(userId, user.getUsername(), oldHwid, ip, "ok",
                        "代理解绑（免费）card=" + card.getCode(), "agent", 0);
                cardLog.log("unbind", "agent", card.getId(), card.getCode(), userId, user.getUsername(),
                        ip, oldHwid, null, null, "代理解绑（免费）", true);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("free", true);
        out.put("deduct_hours", 0);
        out.put("old_machine_code", oldHwid);
        out.put("released_cards", releasedCards);
        out.put("revoked_devices", revokedDevices);
        return out;
    }

    /** 从账号有效期与名下卡上各扣 hours；返回实际扣除的小时数（0 表示没有可扣的时长） */
    private int deductAccountHours(ClientUser user, LocalDateTime now, int hours) {
        boolean any = false;
        if (user.getExpireTime() != null) {
            LocalDateTime after = user.getExpireTime().minusHours(hours);
            user.setExpireTime(after.isBefore(now) ? now : after);
            any = true;
        }
        return any ? hours : 0;
    }

    private void log(Long userId, String username, String hwid, String ip,
                     String result, String message) {
        log(userId, username, hwid, ip, result, message, "self", 0);
    }

    private void log(Long userId, String username, String hwid, String ip,
                     String result, String message, String mode, int deduct) {
        try {
            ClientUnbindLog l = new ClientUnbindLog();
            l.setUserId(userId == null ? 0L : userId);
            l.setUsername(username);
            l.setHwid(hwid);
            l.setIp(ip);
            l.setResult(result);
            l.setMode(mode);
            l.setDeductHours(deduct);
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
