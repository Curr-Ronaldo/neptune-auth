package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 卡密验证（Neptune 客户端每次启动/登录时调用）。
 *
 * 流程：
 *   1. 按 code 查卡密
 *   2. 状态检查：disabled/expired 直接拒；unused 则首次绑定激活；activated 则校验机器码
 *   3. 校验机器码：首次绑定写入，之后必须一致
 *   4. 校验到期时间
 *   5. 写兑换记录 + redeemedCount+1
 */
@Service
public class RedeemService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final DateTimeFormatter ORDER_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT);

    private final AgentCardMapper cardMapper;
    private final AgentCardTypeMapper cardTypeMapper;
    private final AgentRedeemOrderMapper redeemMapper;
    private final LogService logService;
    private final ClientCardLogService cardLog;
    private final CardTypeMachineLockService machineLock;
    private final int maxMachinesPerCard;

    public RedeemService(AgentCardMapper cardMapper,
                         AgentCardTypeMapper cardTypeMapper,
                         AgentRedeemOrderMapper redeemMapper,
                         LogService logService,
                         ClientCardLogService cardLog,
                         CardTypeMachineLockService machineLock,
                         @Value("${neptune.auth.max-machines-per-card:1}") int maxMachinesPerCard) {
        this.cardMapper = cardMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.redeemMapper = redeemMapper;
        this.logService = logService;
        this.cardLog = cardLog;
        this.machineLock = machineLock;
        this.maxMachinesPerCard = maxMachinesPerCard;
    }

    private static String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        char[] out = new char[bytes * 2];
        for (int i = 0; i < bytes; i++) {
            int v = buf[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private String orderNo() {
        return "RD" + LocalDateTime.now().format(ORDER_FMT) + randomHex(4).toLowerCase(Locale.ROOT);
    }

    /**
     * 验证卡密。
     *
     * @param code        卡密码（大小写不敏感，自动去空格转大写）
     * @param machineCode 客户端机器码
     * @param clientIp    客户端 IP
     * @return 成功信息（含到期时间、剩余天数）
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> verify(String code, String machineCode, String clientIp) {
        if (code == null || code.isBlank()) {
            throw new BusinessException("卡密不能为空");
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);

        AgentCard card = cardMapper.selectOne(
                new LambdaQueryWrapper<AgentCard>().eq(AgentCard::getCode, normalized).last("FOR UPDATE"));
        if (card == null) {
            writeOrder(null, normalized, "", 0L, 0L, machineCode, clientIp, "fail", "卡密不存在");
            throw new BusinessException("卡密不存在");
        }

        if (Integer.valueOf(1).equals(card.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }

        AgentCardType type = cardTypeMapper.selectById(card.getCardTypeId());
        String typeName = type == null ? "" : type.getName();

        LocalDateTime now = LocalDateTime.now();

        // 1. 已作废
        if ("disabled".equals(card.getStatus())) {
            writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                    machineCode, clientIp, "fail", "卡密已作废");
            throw new BusinessException("卡密已作废" + (card.getDisabledReason() == null ? "" : "：" + card.getDisabledReason()));
        }

        // 2. 已过期
        if ("expired".equals(card.getStatus())) {
            writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                    machineCode, clientIp, "fail", "卡密已过期");
            throw new BusinessException("卡密已过期");
        }

        String machine = machineCode == null ? "" : machineCode.trim();

        // 3. 首次激活（unused）
        if ("unused".equals(card.getStatus())) {
            if (machine.isEmpty()) {
                writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                        machine, clientIp, "fail", "缺少机器码");
                throw new BusinessException("客户端未提供机器码");
            }
            // 卡型「一机一次」：同一台机器只能成功激活一次该类型卡密（换账号/新注册账号同样受限）
            try {
                machineLock.claim(type, machine, card.getId(), card.getUserId());
            } catch (BusinessException e) {
                writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                        machine, clientIp, "fail", e.getMessage());
                throw e;
            }
            card.setStatus("activated");
            card.setMachineCode(machine);
            card.setActivatedTime(now);
            card.setExpireTime(now.plusHours(card.totalHours()));
            card.setRedeemedCount((card.getRedeemedCount() == null ? 0 : card.getRedeemedCount()) + 1);
            card.setLastRedeemTime(now);
            card.setUpdateBy("client");
            cardMapper.updateById(card);

            writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                    machine, clientIp, "ok", "首次激活");
            logService.write("client", "redeem", "info",
                    "卡密首次激活：" + normalized + " 机器码=" + machine,
                    "client", clientIp);

            cardLog.log("activate", "client", card.getId(), card.getCode(),
                card.getUserId(), null, clientIp, machine, null, null,
                "首次激活，绑定设备", true);

        return result(card, typeName, now, true);
        }

        // 4. 已激活：校验机器码
        String bound = card.getMachineCode() == null ? "" : card.getMachineCode();
        if (maxMachinesPerCard <= 1 && !bound.isEmpty() && !bound.equals(machine)) {
            writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                    machine, clientIp, "fail", "机器码不匹配");
            throw new BusinessException("该卡密已绑定其他机器");
        }

        // 5. 校验到期
        if (card.getExpireTime() != null && card.getExpireTime().isBefore(now)) {
            card.setStatus("expired");
            cardMapper.updateById(card);
            writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                    machine, clientIp, "fail", "卡密已过期");
            throw new BusinessException("卡密已过期");
        }

        // 6. 正常续用
        card.setRedeemedCount((card.getRedeemedCount() == null ? 0 : card.getRedeemedCount()) + 1);
        card.setLastRedeemTime(now);
        card.setUpdateBy("client");
        cardMapper.updateById(card);

        writeOrder(card.getId(), normalized, typeName, card.getCardTypeId(), card.getAgentId(),
                machine, clientIp, "ok", "校验通过");

        cardLog.log("redeem", "client", card.getId(), card.getCode(),
                card.getUserId(), null, clientIp, machine, null, null,
                "续期充值", true);

        return result(card, typeName, now, false);
    }

    private Map<String, Object> result(AgentCard card, String typeName, LocalDateTime now, boolean firstActivation) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("card_code", card.getCode());
        m.put("type_name", typeName);
        m.put("duration_days", card.getDurationDays());
        m.put("duration_hours", card.getDurationHours());
        m.put("total_hours", card.totalHours());
        m.put("activated_at", card.getActivatedTime());
        m.put("expire_at", card.getExpireTime());
        long remainDays = 0;
        long remainMinutes = 0;
        if (card.getExpireTime() != null) {
            remainMinutes = Math.max(0, java.time.Duration.between(now, card.getExpireTime()).toMinutes());
            remainDays = remainMinutes / (24 * 60);
        }
        m.put("remain_days", remainDays);
        m.put("remain_hours", java.math.BigDecimal.valueOf(remainMinutes)
                .divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP));
        m.put("first_activation", firstActivation);
        m.put("machine_code", card.getMachineCode());
        return m;
    }

    private void writeOrder(Long cardId, String code, String typeName, Long typeId, Long agentId,
                            String machine, String ip, String result, String message) {
        AgentRedeemOrder order = new AgentRedeemOrder();
        order.setOrderNo(orderNo());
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

    /** 查询卡密状态（客户端可用于显示剩余天数） */
    public Map<String, Object> status(String code) {
        String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        AgentCard card = cardMapper.selectOne(
                new LambdaQueryWrapper<AgentCard>().eq(AgentCard::getCode, normalized));
        if (card == null) {
            throw new BusinessException("卡密不存在", 404);
        }
        AgentCardType type = cardTypeMapper.selectById(card.getCardTypeId());
        LocalDateTime now = LocalDateTime.now();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("card_code", card.getCode());
        m.put("type_name", type == null ? "" : type.getName());
        m.put("status", card.getStatus());
        m.put("duration_days", card.getDurationDays());
        m.put("duration_hours", card.getDurationHours());
        m.put("total_hours", card.totalHours());
        m.put("activated_at", card.getActivatedTime());
        m.put("expire_at", card.getExpireTime());
        long remain = 0;
        long remainMinutes = 0;
        if (card.getExpireTime() != null) {
            remainMinutes = Math.max(0, java.time.Duration.between(now, card.getExpireTime()).toMinutes());
            remain = remainMinutes / (24 * 60);
        }
        m.put("remain_days", remain);
        m.put("remain_hours", java.math.BigDecimal.valueOf(remainMinutes)
                .divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP));
        m.put("machine_code", card.getMachineCode());
        m.put("redeemed_count", card.getRedeemedCount());
        return m;
    }
}
