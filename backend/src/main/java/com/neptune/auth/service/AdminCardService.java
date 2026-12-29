package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentExtendDetail;
import com.neptune.auth.domain.entity.AgentExtendLog;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentExtendDetailMapper;
import com.neptune.auth.mapper.AgentExtendLogMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 管理端卡密操作 + 批量加时。
 */
@Service
public class AdminCardService {

    private final AgentCardMapper cardMapper;
    private final AgentMapper agentMapper;
    private final AgentExtendLogMapper extendLogMapper;
    private final AgentExtendDetailMapper extendDetailMapper;
    private final CardService cardService;

    public AdminCardService(AgentCardMapper cardMapper,
                            AgentMapper agentMapper,
                            AgentExtendLogMapper extendLogMapper,
                            AgentExtendDetailMapper extendDetailMapper,
                            CardService cardService) {
        this.cardMapper = cardMapper;
        this.agentMapper = agentMapper;
        this.cardService = cardService;
        this.extendLogMapper = extendLogMapper;
        this.extendDetailMapper = extendDetailMapper;
    }

    // ══ 单卡操作 ══════════════════════════════════════════════════

    /** 封停 */
    @Transactional
    public Map<String, Object> disable(Long id, String reason) {
        return disable(id, reason, null);
    }

    @Transactional
    public Map<String, Object> disable(Long id, String reason, Long actorAdminId) {
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        if ("disabled".equals(c.getStatus())) {
            throw new BusinessException("该卡已封停");
        }
        c.setStatus("disabled");
        c.setDisabledReason(reason == null || reason.isBlank() ? "管理员封停" : reason);
        c.setDisabledBy("admin");
        c.setDisabledByAdminId(actorAdminId);
        c.setDisabledByAgentId(null);
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id);
    }

    /** 解封 */
    @Transactional
    public Map<String, Object> enable(Long id) {
        return enable(id, null, null);
    }

    @Transactional
    public Map<String, Object> enable(Long id, Long actorAdminId, String role) {
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        if (!"disabled".equals(c.getStatus())) {
            throw new BusinessException("该卡未封停");
        }
        if (actorAdminId == null || !"superadmin".equals(role)) {
            throw new BusinessException("请由超级管理员通过专用解封接口恢复", 403);
        }
        if ("agent-ban".equals(c.getDisabledBy())) {
            throw new BusinessException("请通过专用手动解封接口恢复", 403);
        }
        boolean alive = c.getExpireTime() != null && c.getExpireTime().isAfter(LocalDateTime.now());
        c.setStatus(alive ? "activated" : "expired");
        c.setDisabledReason(null);
        c.setDisabledBy(null);
        c.setDisabledByAgentId(null);
        c.setDisabledByAdminId(null);
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id);
    }

    /** 作废（永久，不可解封） */
    @Transactional
    public Map<String, Object> voidCard(Long id, String reason) {
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        c.setStatus("void");
        c.setDisabledReason(reason == null || reason.isBlank() ? "管理员作废" : reason);
        c.setDisabledBy("admin");
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id);
    }

    /** 单卡延期 */
    @Transactional
    public Map<String, Object> extendOne(Long id, int days, String reason) {
        if (days <= 0) throw new BusinessException("延期天数必须大于 0");
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        if ("disabled".equals(c.getStatus())) {
            throw new BusinessException("请先通过专用解封接口恢复卡密", 403);
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime base = c.getExpireTime();
        if (base == null || base.isBefore(now)) base = now;
        c.setExpireTime(base.plusDays(days));
        if (!"activated".equals(c.getStatus())) {
            c.setStatus("activated");
            if (c.getActivatedTime() == null) c.setActivatedTime(now);
        }
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id, "expire_time", c.getExpireTime());
    }

    /** 强制解绑：清空机器码，卡回到 unused */
    @Transactional
    public Map<String, Object> unbind(Long id) {
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        if ("disabled".equals(c.getStatus())) {
            throw new BusinessException("请先通过专用解封接口恢复卡密", 403);
        }
        c.setMachineCode("");
        c.setUserId(null);
        c.setStatus("unused");
        c.setActivatedTime(null);
        c.setExpireTime(null);
        c.setRedeemedCount(0);
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id);
    }

    /** 转移代理 */
    @Transactional
    public Map<String, Object> transfer(Long id, Long toAgentId) {
        AgentCard c = mustGet(id);
        if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
            throw new BusinessException("请通过所属代理登录频率解封接口恢复");
        }
        if ("disabled".equals(c.getStatus())) {
            throw new BusinessException("请先通过专用解封接口恢复卡密", 403);
        }
        Agent a = agentMapper.selectById(toAgentId);
        if (a == null) throw new BusinessException("目标代理不存在", 404);
        c.setAgentId(toAgentId);
        c.setUpdateBy("admin");
        cardMapper.updateById(c);
        return Map.of("ok", true, "id", id, "agent_id", toAgentId);
    }

    /** 批量操作：disable / enable / void / delete */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> batch(List<Long> ids, String action, String reason) {
        return batch(ids, action, reason, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> batch(List<Long> ids, String action, String reason,
                                     Long actorAdminId, String role) {
        if (ids == null || ids.isEmpty()) throw new BusinessException("请选择卡密");
        if (ids.size() > 500) throw new BusinessException("单次最多处理 500 张");

        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .in(AgentCard::getId, ids).orderByAsc(AgentCard::getId).last("FOR UPDATE"));
        for (AgentCard c : cards) {
            if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                throw new BusinessException("请通过所属代理登录频率解封接口恢复");
            }
        }
        if ("enable".equals(action) && cards.stream().anyMatch(c -> "agent-ban".equals(c.getDisabledBy()))) {
            throw new BusinessException("请通过专用手动解封接口恢复", 403);
        }
        if ("enable".equals(action) && (actorAdminId == null || !"superadmin".equals(role))) {
            throw new BusinessException("请由超级管理员通过专用解封接口恢复", 403);
        }
        if ("delete".equals(action)) {
            if (cards.size() != ids.stream().distinct().count()) {
                throw new BusinessException("部分卡密已变化，请刷新列表后重试");
            }
            Map<Long, List<Long>> idsByAgent = new LinkedHashMap<>();
            for (AgentCard card : cards) {
                if (card.getActivatedTime() != null) {
                    throw new BusinessException("已激活卡密不可删除，请使用作废退回余额");
                }
                if (card.getAgentId() == null) {
                    throw new BusinessException("卡密归属代理无效");
                }
                idsByAgent.computeIfAbsent(card.getAgentId(), key -> new ArrayList<>()).add(card.getId());
            }
            int affected = 0;
            java.math.BigDecimal refund = java.math.BigDecimal.ZERO;
            for (Map.Entry<Long, List<Long>> entry : idsByAgent.entrySet()) {
                Map<String, Object> result = cardService.batchAction(entry.getKey(), entry.getValue(), "delete");
                affected += ((Number) result.get("affected")).intValue();
                refund = refund.add((java.math.BigDecimal) result.get("refund"));
            }
            return Map.of("ok", true, "affected", affected, "refund", refund);
        }

        int affected = 0;
        for (Long id : ids) {
            try {
                switch (action) {
                    case "disable" -> { disable(id, reason, actorAdminId); affected++; }
                    case "enable" -> { enable(id, actorAdminId, role); affected++; }
                    case "void" -> { voidCard(id, reason); affected++; }
                    default -> throw new BusinessException("不支持的操作：" + action);
                }
            } catch (BusinessException ignored) {
                // 单条状态不匹配时跳过，其余卡密继续处理
            }
        }
        return Map.of("ok", true, "affected", affected);
    }

    // ══ 批量加时 ══════════════════════════════════════════════════

    /** 预演：算出会影响多少用户、多少卡、多少天 */
    public Map<String, Object> previewExtend(String scope, String scopeValue, String addMode,
                                             int addDays, Double addPercent, String untilDate) {
        List<AgentCard> targets = resolveTargets(scope, scopeValue, true, false);
        long machines = targets.stream().map(AgentCard::getMachineCode)
                .filter(m -> m != null && !m.isBlank()).distinct().count();

        long totalDays = 0;
        for (AgentCard c : targets) {
            totalDays += computeAddDays(c, addMode, addDays, addPercent, untilDate);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("machines", machines);
        out.put("cards", targets.size());
        out.put("total_days", totalDays);
        out.put("years", Math.round(totalDays / 365.0 * 10) / 10.0);
        return out;
    }

    /** 执行加时 */
    @Transactional
    public Map<String, Object> executeExtend(String scope, String scopeValue, String addMode,
                                             int addDays, Double addPercent, String untilDate,
                                             String reason, Long adminId, String adminName,
                                             boolean includeExpired) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException("请填写加时原因");
        }
        List<AgentCard> targets = resolveTargets(scope, scopeValue, includeExpired, true);
        for (AgentCard c : targets) {
            if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                throw new BusinessException("请通过所属代理登录频率解封接口恢复");
            }
            if ("disabled".equals(c.getStatus())) {
                throw new BusinessException("请先通过专用解封接口恢复卡密", 403);
            }
        }
        if (targets.isEmpty()) {
            throw new BusinessException("筛选条件下没有可加时的卡");
        }

        String batchNo = "EXT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        LocalDateTime now = LocalDateTime.now();
        int affected = 0;
        long totalDays = 0;
        java.util.Set<String> machines = new java.util.HashSet<>();

        for (AgentCard c : targets) {
            int days = computeAddDays(c, addMode, addDays, addPercent, untilDate);
            if (days <= 0) continue;

            LocalDateTime oldExpire = c.getExpireTime();
            LocalDateTime base = oldExpire;
            if (base == null || base.isBefore(now)) base = now;
            LocalDateTime newExpire = base.plusDays(days);

            c.setExpireTime(newExpire);
            if (!"activated".equals(c.getStatus())) {
                c.setStatus("activated");
                if (c.getActivatedTime() == null) c.setActivatedTime(now);
            }
            c.setUpdateBy("admin");
            cardMapper.updateById(c);

            // 明细
            AgentExtendDetail d = new AgentExtendDetail();
            d.setBatchNo(batchNo);
            d.setCardId(c.getId());
            d.setMachineCode(c.getMachineCode());
            d.setOldExpire(oldExpire);
            d.setNewExpire(newExpire);
            extendDetailMapper.insert(d);

            affected++;
            totalDays += days;
            if (c.getMachineCode() != null && !c.getMachineCode().isBlank()) {
                machines.add(c.getMachineCode());
            }
        }

        // 批次日志
        AgentExtendLog log = new AgentExtendLog();
        log.setBatchNo(batchNo);
        log.setScope(scope);
        log.setScopeValue(scopeValue);
        log.setAddMode(addMode);
        log.setAddDays(addDays);
        log.setAddPercent(addPercent == null ? null : java.math.BigDecimal.valueOf(addPercent));
        log.setUntilDate(untilDate);
        log.setAffectedMachines(machines.size());
        log.setAffectedCards(affected);
        log.setReason(reason.trim());
        log.setAdminId(adminId);
        log.setAdminName(adminName);
        log.setReversible(1);
        log.setReverted(0);
        extendLogMapper.insert(log);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("batch_no", batchNo);
        out.put("machines", machines.size());
        out.put("cards", affected);
        out.put("total_days", totalDays);
        return out;
    }

    /** 撤销加时（24h 内） */
    @Transactional
    public Map<String, Object> revertExtend(String batchNo) {
        AgentExtendLog log = extendLogMapper.selectOne(new LambdaQueryWrapper<AgentExtendLog>()
                .eq(AgentExtendLog::getBatchNo, batchNo));
        if (log == null) throw new BusinessException("批次不存在", 404);
        if (log.getReverted() != null && log.getReverted() == 1) {
            throw new BusinessException("该批次已撤销");
        }
        if (log.getReversible() == null || log.getReversible() != 1) {
            throw new BusinessException("该批次不可撤销");
        }
        if (log.getCreateTime() != null && log.getCreateTime().isBefore(LocalDateTime.now().minusHours(24))) {
            throw new BusinessException("超过 24 小时，不可撤销");
        }

        List<AgentExtendDetail> details = extendDetailMapper.selectList(
                new LambdaQueryWrapper<AgentExtendDetail>().eq(AgentExtendDetail::getBatchNo, batchNo));

        int restored = 0;
        for (AgentExtendDetail d : details) {
            AgentCard c = cardMapper.selectOne(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getId, d.getCardId()).last("FOR UPDATE"));
            if (c == null) continue;
            if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                throw new BusinessException("请通过所属代理登录频率解封接口恢复");
            }
            if ("disabled".equals(c.getStatus())) {
                throw new BusinessException("请先通过专用解封接口恢复卡密", 403);
            }
            c.setExpireTime(d.getOldExpire());
            if (d.getOldExpire() == null || d.getOldExpire().isBefore(LocalDateTime.now())) {
                c.setStatus("expired");
            }
            c.setUpdateBy("admin-revert");
            cardMapper.updateById(c);
            restored++;
        }

        log.setReverted(1);
        log.setRevertedAt(LocalDateTime.now());
        extendLogMapper.updateById(log);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("restored", restored);
        return out;
    }

    /** 加时记录列表 */
    public Map<String, Object> extendLogs(int page, int pageSize) {
        var p = extendLogMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize),
                new LambdaQueryWrapper<AgentExtendLog>().orderByDesc(AgentExtendLog::getCreateTime));

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentExtendLog l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("batch_no", l.getBatchNo());
            m.put("scope", l.getScope());
            m.put("scope_value", l.getScopeValue());
            m.put("add_mode", l.getAddMode());
            m.put("add_days", l.getAddDays());
            m.put("add_percent", l.getAddPercent());
            m.put("until_date", l.getUntilDate());
            m.put("affected_machines", l.getAffectedMachines());
            m.put("affected_cards", l.getAffectedCards());
            m.put("reason", l.getReason());
            m.put("admin_name", l.getAdminName());
            m.put("reversible", l.getReversible());
            m.put("reverted", l.getReverted());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    // ══ 内部 ═══════════════════════════════════════════════════════

    /** 按 scope 解析目标卡集合 */
    private List<AgentCard> resolveTargets(String scope, String scopeValue, boolean includeExpired, boolean forUpdate) {
        LambdaQueryWrapper<AgentCard> qw = new LambdaQueryWrapper<>();
        qw.ne(AgentCard::getMachineCode, "");
        LocalDateTime now = LocalDateTime.now();

        switch (scope == null ? "" : scope) {
            case "all" -> { }  // 全部
            case "unexpired" -> {
                qw.eq(AgentCard::getStatus, "activated").gt(AgentCard::getExpireTime, now);
            }
            case "expired" -> {
                qw.and(w -> w.eq(AgentCard::getStatus, "expired")
                        .or().lt(AgentCard::getExpireTime, now));
            }
            case "agent" -> {
                Long aid = parseLong(scopeValue);
                if (aid == null) throw new BusinessException("缺少代理 id");
                qw.eq(AgentCard::getAgentId, aid);
            }
            case "type" -> {
                Long tid = parseLong(scopeValue);
                if (tid == null) throw new BusinessException("缺少类型 id");
                qw.eq(AgentCard::getCardTypeId, tid);
            }
            case "batch" -> {
                if (scopeValue == null || scopeValue.isBlank()) throw new BusinessException("缺少批次号");
                qw.eq(AgentCard::getBatchId, scopeValue);
            }
            case "manual" -> {
                if (scopeValue == null || scopeValue.isBlank()) throw new BusinessException("缺少机器码列表");
                List<String> machines = new ArrayList<>();
                for (String s : scopeValue.split("[,\\n\\r]+")) {
                    if (!s.isBlank()) machines.add(s.trim());
                }
                if (machines.isEmpty()) throw new BusinessException("机器码列表为空");
                qw.in(AgentCard::getMachineCode, machines);
            }
            default -> throw new BusinessException("未知的筛选范围：" + scope);
        }

        if (!includeExpired && !"expired".equals(scope)) {
            qw.gt(AgentCard::getExpireTime, now);
        }
        // 不含已作废
        qw.ne(AgentCard::getStatus, "void");
        if (forUpdate) qw.orderByAsc(AgentCard::getId).last("FOR UPDATE");
        return cardMapper.selectList(qw);
    }

    /** 计算单卡应加天数 */
    private int computeAddDays(AgentCard c, String mode, int days, Double percent, String untilDate) {
        if ("percent".equals(mode)) {
            if (percent == null || percent <= 0) return 0;
            LocalDateTime base = c.getExpireTime();
            LocalDateTime now = LocalDateTime.now();
            if (base == null || base.isBefore(now)) return 0;
            long remain = java.time.Duration.between(now, base).toDays();
            return (int) Math.max(1, Math.round(remain * percent / 100.0));
        }
        if ("until".equals(mode)) {
            if (untilDate == null || untilDate.isBlank()) return 0;
            try {
                LocalDateTime until = LocalDateTime.parse(untilDate.length() == 10
                        ? untilDate + "T23:59:59" : untilDate);
                LocalDateTime base = c.getExpireTime();
                LocalDateTime now = LocalDateTime.now();
                if (base == null || base.isBefore(now)) base = now;
                long d = java.time.Duration.between(base, until).toDays();
                return (int) Math.max(0, d);
            } catch (Exception e) {
                return 0;
            }
        }
        return Math.max(1, days);
    }

    private AgentCard mustGet(Long id) {
        AgentCard c = cardMapper.selectOne(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getId, id).last("FOR UPDATE"));
        if (c == null) throw new BusinessException("卡密不存在", 404);
        return c;
    }

    private static Long parseLong(String s) {
        try {
            return Long.parseLong(String.valueOf(s).trim());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 作者端生成卡密：agentId 为空时生成平台卡密（归属作者端 1）；
     * 传入 agentId 时仍按旧逻辑为该代理生成，均不扣代理余额。
     */
    public Map<String, Object> generate(Long agentId, Long cardTypeId, int count, String remark) {
        if (agentId == null) {
            return cardService.generatePlatform(cardTypeId, count, remark);
        }
        return cardService.generate(agentId, cardTypeId, count, remark, true);
    }
}
