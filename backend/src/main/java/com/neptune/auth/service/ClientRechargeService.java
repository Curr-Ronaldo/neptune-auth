package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.common.NpOrderNo;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 卡密充进账号（对齐 QPLib 的 "QPUserPay" 语义：账号 + 卡密 → 账号有效期变长）。
 *
 * 与 {@link RedeemService} 的分工：
 * - RedeemService：卡密 ↔ 机器，硬件绑定，反复校验只延长卡的到期时间（老模式，保留）
 * - 本服务：卡密 ↔ 账号，**一张卡只能充一次**，天数累加到 client_user.expire_time
 *
 * 安全要点：只有 {@code unused} 的卡能充。已 activated 的卡（老模式被设备吃掉的）
 * 一律拒绝，否则同一张卡反复充值就能刷出无限天数。
 */
@Service
public class ClientRechargeService {

    private final AgentCardMapper cardMapper;
    private final AgentCardTypeMapper cardTypeMapper;
    private final AgentRedeemOrderMapper redeemMapper;
    private final ClientUserMapper userMapper;
    private final ClientCardLogService cardLog;
    private final LogService logService;
    private final CardTypeMachineLockService machineLock;

    public ClientRechargeService(AgentCardMapper cardMapper,
                                 AgentCardTypeMapper cardTypeMapper,
                                 AgentRedeemOrderMapper redeemMapper,
                                 ClientUserMapper userMapper,
                                 ClientCardLogService cardLog,
                                 LogService logService,
                                 CardTypeMachineLockService machineLock) {
        this.cardMapper = cardMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.redeemMapper = redeemMapper;
        this.userMapper = userMapper;
        this.cardLog = cardLog;
        this.logService = logService;
        this.machineLock = machineLock;
    }

    /**
     * 把卡密充进账号。
     *
     * @param user        已通过密码校验的账号
     * @param code        卡密码（大小写不敏感）
     * @param machineCode 当前设备指纹（写进卡，便于后台按机器追卡）
     * @param ip          客户端 IP
     * @return 充值结果（含充值前后账号有效期、剩余天数）
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> recharge(ClientUser user, String code, String machineCode, String ip) {
        if (user == null || user.getId() == null) {
            throw new BusinessException("账号不存在", 401);
        }
        if (code == null || code.isBlank()) {
            throw new BusinessException("请输入卡密");
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        String machine = machineCode == null ? "" : machineCode.trim();

        AgentCard card = cardMapper.selectOne(
                new LambdaQueryWrapper<AgentCard>().eq(AgentCard::getCode, normalized).last("FOR UPDATE"));
        if (card == null) {
            writeOrder(null, normalized, "", 0L, 0L, machine, ip, "fail", "该卡密不存在，请核对后重试");
            cardLog.log("recharge", "client", null, normalized, user.getId(), user.getUsername(),
                    ip, machine, null, null, "该卡密不存在，请核对后重试", false);
            throw new BusinessException("该卡密不存在，请核对后重试");
        }

        if (Integer.valueOf(1).equals(card.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }

        AgentCardType type = cardTypeMapper.selectById(card.getCardTypeId());
        String typeName = type == null ? "" : type.getName();

        // 1. 状态：作废 / 过期
        if ("disabled".equals(card.getStatus())) {
            fail(card, user, normalized, typeName, machine, ip, "该卡密已被作废，无法使用");
        }
        if ("expired".equals(card.getStatus())) {
            fail(card, user, normalized, typeName, machine, ip, "该卡密已过期，请更换新卡");
        }

        // 2. 已被别人吃掉
        if (card.getUserId() != null && !card.getUserId().equals(user.getId())) {
            fail(card, user, normalized, typeName, machine, ip, "该卡密已充值到其他账号");
        }
        if (card.getUserId() != null && card.getUserId().equals(user.getId())) {
            fail(card, user, normalized, typeName, machine, ip, "该卡密已被充值，请勿重复使用");
        }

        // 3. 只允许未激活的卡
        if (!"unused".equals(card.getStatus())) {
            fail(card, user, normalized, typeName, machine, ip, "该卡密已用于设备激活，无法充入账号");
        }

        // 4. 机器码必填（后台追卡用，不做第二层绑定）
        if (machine.isEmpty()) {
            fail(card, user, normalized, typeName, machine, ip, "客户端未提供机器码");
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime before = user.getExpireTime();

        int days = card.getDurationDays() == null ? 0 : card.getDurationDays();
        int extraHours = card.getDurationHours() == null ? 0 : card.getDurationHours();
        long totalHours = days * 24L + extraHours;
        if (totalHours <= 0) {
            fail(card, user, normalized, typeName, machine, ip, "卡密类型有效期异常");
        }

        // 4.5 卡型「一机一次」：同一台机器只能成功激活一次该类型卡密（换账号/新注册账号同样受限）
        try {
            machineLock.claim(type, machine, card.getId(), user.getId());
        } catch (BusinessException e) {
            fail(card, user, normalized, typeName, machine, ip, e.getMessage());
        }

        // 5. 卡：标记 occupied（状态枚举不变，仍是 activated），记归属
        card.setStatus("activated");
        card.setActivatedTime(now);
        card.setExpireTime(now.plusHours(totalHours));
        card.setMachineCode(machine);
        card.setUserId(user.getId());
        card.setRedeemedCount((card.getRedeemedCount() == null ? 0 : card.getRedeemedCount()) + 1);
        card.setLastRedeemTime(now);
        card.setUpdateBy("client");
        cardMapper.updateById(card);

        // 6. 账号：max(now, 旧到期) + 总小时数
        LocalDateTime base = before == null || before.isBefore(now) ? now : before;
        LocalDateTime after = base.plusHours(totalHours);
        user.setExpireTime(after);
        if (user.getMachineCode() == null || user.getMachineCode().isBlank()) {
            user.setMachineCode(machine);
        }
        userMapper.updateById(user);

        String durationLabel = durationText(days, extraHours);
        writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                machine, ip, "ok", "充值入账号 " + user.getUsername() + " 共 " + durationLabel);
        cardLog.log("recharge", "client", card.getId(), normalized, user.getId(), user.getUsername(),
                ip, machine, null, null, "充值成功 +" + durationLabel, true);
        logService.write("client", "recharge", "info",
                "账号 " + user.getUsername() + " 充值 " + normalized + " 共 " + durationLabel,
                "client", ip);

        long remainMinutes = Math.max(0, java.time.Duration.between(now, after).toMinutes());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("card_code", normalized);
        out.put("type_name", typeName);
        out.put("add_days", days);
        out.put("add_hours", totalHours);
        out.put("duration_hours", extraHours);
        out.put("total_hours", totalHours);
        out.put("account_expire_before", before);
        out.put("account_expire_after", after);
        out.put("remain_days", remainMinutes / (24 * 60));
        out.put("remain_hours", java.math.BigDecimal.valueOf(remainMinutes)
                .divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP));
        out.put("machine_code", machine);
        return out;
    }

    private static String durationText(int days, int hours) {
        if (days > 0 && hours > 0) return days + " 天 " + hours + " 小时";
        if (days > 0) return days + " 天";
        return hours + " 小时";
    }

    /** 卡密状态不达标时的统一出口（写单 + 写日志 + 抛异常） */
    private void fail(AgentCard card, ClientUser user, String code, String typeName,
                      String machine, String ip, String message) {
        writeOrder(card.getId(), code, typeName, card.getCardTypeId(), card.getAgentId(),
                machine, ip, "fail", message);
        cardLog.log("recharge", "client", card.getId(), code, user.getId(), user.getUsername(),
                ip, machine, null, null, message, false);
        throw new BusinessException(message);
    }

    private void writeOrder(Long cardId, String code, String typeName, Long typeId, Long agentId,
                            String machine, String ip, String result, String message) {
        AgentRedeemOrder order = new AgentRedeemOrder();
        order.setOrderNo(NpOrderNo.next());
        order.setCardId(cardId == null ? 0L : cardId);
        order.setCardCode(code);
        order.setCardTypeId(typeId == null ? 0L : typeId);
        order.setCardTypeName(typeName == null ? "" : typeName);
        order.setAgentId(agentId == null ? 0L : agentId);
        order.setMachineCode(machine == null ? "" : machine);
        order.setClientIp(ip == null ? "" : ip);
        order.setResult(result);
        order.setMessage(message);
        redeemMapper.insert(order);
    }
}
