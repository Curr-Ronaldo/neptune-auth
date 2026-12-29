package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentGenerateBatch;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 代理发展代理（下级）+ 给下级划拨额度。
 *
 * 规则：总代理只由超级管理员管理端创建；代理端创建的账号始终挂在当前代理名下，逐级向下。
 */
@Service
public class AgentSubAgentService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final AgentGenerateBatchMapper batchMapper;
    private final AgentLoginGuardService loginGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AgentSubAgentService(AgentMapper agentMapper, AgentCardMapper cardMapper,
                                AgentLedgerMapper ledgerMapper, AgentGenerateBatchMapper batchMapper,
                                AgentLoginGuardService loginGuard) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.ledgerMapper = ledgerMapper;
        this.batchMapper = batchMapper;
        this.loginGuard = loginGuard;
    }

    /** 是否总代理（parent_id 为空） */
    public boolean isRoot(Agent a) {
        return a != null && a.getParentId() == null;
    }

    /** 实际计费单价：总代理 = 单价 × 折扣，下级 = 自己单价（与 CardService.billingUnitPrice 一致） */
    private static BigDecimal billingUnitPrice(Agent agent) {
        BigDecimal unitPrice = agent.getUnitPrice() == null ? BigDecimal.ZERO : agent.getUnitPrice();
        if (agent.getParentId() == null || agent.getParentId() <= 1L) {
            BigDecimal discount = agent.getDiscount() == null ? BigDecimal.ONE : agent.getDiscount();
            return unitPrice.multiply(discount).setScale(4, RoundingMode.HALF_UP);
        }
        return unitPrice;
    }

    /** 直接下级列表 */
    public Map<String, Object> list(Long agentId) {
        List<Agent> kids = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getParentId, agentId)
                .eq(Agent::getDeleted, 0)
                .orderByAsc(Agent::getId));

        Map<Long, List<Agent>> grandChildren = new LinkedHashMap<>();
        if (!kids.isEmpty()) {
            List<Long> kidIds = new ArrayList<>();
            for (Agent kid : kids) kidIds.add(kid.getId());
            List<Agent> grandchildren = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                    .in(Agent::getParentId, kidIds)
                    .eq(Agent::getDeleted, 0));
            for (Agent child : grandchildren) {
                grandChildren.computeIfAbsent(child.getParentId(), id -> new ArrayList<>()).add(child);
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (Agent k : kids) {
            List<Agent> children = grandChildren.getOrDefault(k.getId(), List.of());
            BigDecimal minChildPrice = null;
            for (Agent child : children) {
                if (child.getUnitPrice() != null
                        && (minChildPrice == null || child.getUnitPrice().compareTo(minChildPrice) < 0)) {
                    minChildPrice = child.getUnitPrice();
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", k.getId());
            m.put("username", k.getUsername());
            m.put("unit_price", k.getUnitPrice());
            m.put("balance", k.getBalance());
            m.put("enabled", k.getEnabled());
            m.put("login_frozen", loginGuard.isFrozen(k.getId()));
            m.put("must_change_pwd", k.getMustChangePwd() != null && k.getMustChangePwd() == 1);
            m.put("max_batch", k.getMaxBatch());
            m.put("create_time", k.getCreateTime());
            m.put("children", children.size());
            m.put("min_child_price", minChildPrice);
            m.put("cards", cardMapper.selectCount(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getAgentId, k.getId())));
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    private Agent requireEnabledActor(Long actorId) {
        Agent actor = agentMapper.selectById(actorId);
        if (actor == null || actor.getDeleted() != null && actor.getDeleted() == 1
                || actor.getEnabled() == null || actor.getEnabled() != 1) {
            throw new BusinessException("上级代理不存在或已停用", 403);
        }
        return actor;
    }

    private Agent requireDirectChild(Long actorId, Long targetId) {
        Agent target = agentMapper.selectById(targetId);
        if (target == null || target.getDeleted() != null && target.getDeleted() == 1) {
            throw new BusinessException("下级代理不存在", 404);
        }
        if (target.getParentId() == null || !target.getParentId().equals(actorId)) {
            throw new BusinessException("只能操作自己的直接下级", 403);
        }
        return target;
    }

    /** 仅允许已启用的上级代理启停自己的直接下级。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> toggleEnabled(Long actorId, Long targetId, boolean enabled) {
        Agent actor = requireEnabledActor(actorId);
        Agent target = requireDirectChild(actorId, targetId);
        target.setEnabled(enabled ? 1 : 0);
        target.setUpdateBy("agent:" + actor.getUsername());
        agentMapper.updateById(target);
        return Map.of("ok", true, "enabled", target.getEnabled());
    }

    /** 重置直接下级密码，并强制其下次登录修改密码。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> resetPassword(Long actorId, Long targetId, String password) {
        Agent actor = requireEnabledActor(actorId);
        Agent target = requireDirectChild(actorId, targetId);
        if (password == null || password.length() < 6) {
            throw new BusinessException("临时密码至少 6 位");
        }
        target.setPassword(encoder.encode(password));
        target.setMustChangePwd(1);
        target.setUpdateBy("agent:" + actor.getUsername());
        agentMapper.updateById(target);
        return Map.of("ok", true, "must_change_password", true);
    }

    /** 调整直接下级的单批次制卡上限。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateMaxBatch(Long actorId, Long targetId, Integer maxBatch) {
        Agent actor = requireEnabledActor(actorId);
        Agent target = requireDirectChild(actorId, targetId);
        if (maxBatch == null || maxBatch <= 0 || maxBatch > 100000) {
            throw new BusinessException("单批制卡上限需在 1–100000 之间");
        }
        target.setMaxBatch(maxBatch);
        target.setUpdateBy("agent:" + actor.getUsername());
        agentMapper.updateById(target);
        return Map.of("ok", true, "max_batch", maxBatch);
    }

    /** 直接下级详情：账号状态、卡密统计、最近批次与流水。 */
    public Map<String, Object> detail(Long actorId, Long targetId) {
        requireEnabledActor(actorId);
        return buildDetail(requireDirectChild(actorId, targetId));
    }

    /** 超级管理员查看任意未删除代理的详情。 */
    public Map<String, Object> detailForAdmin(Long targetId) {
        Agent target = agentMapper.selectById(targetId);
        if (target == null || target.getDeleted() != null && target.getDeleted() == 1) {
            throw new BusinessException("代理不存在", 404);
        }
        return buildDetail(target);
    }

    private Map<String, Object> buildDetail(Agent target) {
        Long targetId = target.getId();
        List<Agent> children = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getParentId, targetId)
                .eq(Agent::getDeleted, 0));
        BigDecimal minChildPrice = null;
        for (Agent child : children) {
            if (child.getUnitPrice() != null
                    && (minChildPrice == null || child.getUnitPrice().compareTo(minChildPrice) < 0)) {
                minChildPrice = child.getUnitPrice();
            }
        }

        Map<String, Object> account = new LinkedHashMap<>();
        account.put("id", target.getId());
        account.put("username", target.getUsername());
        account.put("discount", target.getDiscount());
        account.put("unit_price", target.getUnitPrice());
        account.put("balance", target.getBalance());
        account.put("enabled", target.getEnabled());
        account.put("login_frozen", loginGuard.isFrozen(targetId));
        account.put("must_change_pwd", target.getMustChangePwd() != null && target.getMustChangePwd() == 1);
        account.put("max_batch", target.getMaxBatch());
        account.put("create_time", target.getCreateTime());
        account.put("last_login_time", target.getLastLoginTime());
        account.put("last_login_ip", target.getLastLoginIp());
        account.put("update_by", target.getUpdateBy());
        account.put("update_time", target.getUpdateTime());
        account.put("direct_children", children.size());
        account.put("min_child_price", minChildPrice);

        Map<String, Object> rawCards = cardMapper.cardStatusSummary(targetId, null, null, LocalDateTime.now());
        Map<String, Object> cards = new LinkedHashMap<>();
        cards.put("total", cardMapper.selectCount(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getAgentId, targetId)));
        cards.put("unused", rawCards == null ? 0 : rawCards.get("unused_count"));
        cards.put("active", rawCards == null ? 0 : rawCards.get("active_count"));
        cards.put("expiring", rawCards == null ? 0 : rawCards.get("expiring_count"));
        cards.put("disabled", rawCards == null ? 0 : rawCards.get("disabled_count"));
        cards.put("refundable_value", rawCards == null ? 0 : rawCards.get("refundable_value"));

        List<AgentGenerateBatch> batchRows = batchMapper.selectList(new LambdaQueryWrapper<AgentGenerateBatch>()
                .eq(AgentGenerateBatch::getAgentId, targetId)
                .orderByDesc(AgentGenerateBatch::getCreateTime)
                .orderByDesc(AgentGenerateBatch::getId)
                .last("LIMIT 10"));
        List<Map<String, Object>> batches = new ArrayList<>();
        for (AgentGenerateBatch b : batchRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("batch_id", b.getBatchId());
            m.put("card_type_name", b.getTypeName());
            m.put("cards", b.getCards());
            m.put("days_each", b.getDaysEach());
            m.put("hours_each", b.getHoursEach());
            m.put("unit_price", b.getUnitPrice());
            m.put("amount", b.getAmount());
            m.put("remark", b.getRemark());
            m.put("created_at", b.getCreateTime());
            batches.add(m);
        }

        List<AgentLedger> ledgerRows = ledgerMapper.selectList(new LambdaQueryWrapper<AgentLedger>()
                .eq(AgentLedger::getAgentId, targetId)
                .orderByDesc(AgentLedger::getCreateTime)
                .orderByDesc(AgentLedger::getId)
                .last("LIMIT 10"));
        List<Map<String, Object>> ledgers = new ArrayList<>();
        for (AgentLedger l : ledgerRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("created_at", l.getCreateTime());
            m.put("biz_type", l.getBizType());
            m.put("amount", l.getAmount());
            m.put("balance_after", l.getBalanceAfter());
            m.put("unit_price", l.getUnitPrice());
            m.put("operator", l.getOperator());
            m.put("remark", l.getRemark());
            m.put("ref", l.getRef());
            ledgers.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("account", account);
        out.put("cards", cards);
        out.put("batch_count", batchMapper.selectCount(new LambdaQueryWrapper<AgentGenerateBatch>()
                .eq(AgentGenerateBatch::getAgentId, targetId)));
        out.put("recent_batches", batches);
        out.put("ledger_count", ledgerMapper.selectCount(new LambdaQueryWrapper<AgentLedger>()
                .eq(AgentLedger::getAgentId, targetId)));
        out.put("recent_ledgers", ledgers);
        return out;
    }

    /** Only an ancestor in the target's parent chain may clear its permanent login freeze. */
    public Map<String, Object> unlockLogin(Long actorId, Long targetId) {
        Agent actor = agentMapper.selectById(actorId);
        Agent target = agentMapper.selectById(targetId);
        if (actor == null || actor.getEnabled() == null || actor.getEnabled() != 1) {
            throw new BusinessException("上级代理不存在或已停用", 403);
        }
        if (target == null || target.getDeleted() != null && target.getDeleted() == 1) {
            throw new BusinessException("下级代理不存在", 404);
        }
        Long parentId = target.getParentId();
        boolean ancestor = false;
        int depth = 0;
        while (parentId != null && depth++ < 16) {
            if (parentId.equals(actorId)) {
                ancestor = true;
                break;
            }
            Agent parent = agentMapper.selectById(parentId);
            parentId = parent == null ? null : parent.getParentId();
        }
        if (!ancestor) {
            throw new BusinessException("仅目标代理的上级可以解除登录冻结", 403);
        }
        loginGuard.unfreeze(targetId);
        return Map.of("ok", true, "agent_id", targetId, "login_frozen", false);
    }

    /**
     * 创建下级代理。
     *
     * @param subUnitPrice 下级的提卡单价（元/小时），不能低于自己
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(Long parentId, String username, String password,
                                      BigDecimal subUnitPrice, Integer maxBatch) {
        Agent parent = agentMapper.selectById(parentId);
        if (parent == null || parent.getEnabled() == null || parent.getEnabled() != 1) {
            throw new BusinessException("上级代理不存在或已停用", 403);
        }
        if (parent.getCanCreateType() != null && parent.getCanCreateType() == 0) {
            // 复用同一个开关位作为"允许发展下级"，默认开启
            // 注意：can_create_type=0 只表示不能自建卡种，不限制发展下级
        }
        if (username == null || !username.trim().matches("[a-zA-Z0-9_]{6,32}")) {
            throw new BusinessException("账号只能包含字母、数字、下划线，6-32 位");
        }
        if (password == null || password.length() < 6) {
            throw new BusinessException("初始密码至少 6 位");
        }
        if (agentMapper.selectCount(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getUsername, username.trim())) > 0) {
            throw new BusinessException("账号「" + username.trim() + "」已存在");
        }

        BigDecimal selfPrice = billingUnitPrice(parent);
        if (subUnitPrice == null || subUnitPrice.compareTo(selfPrice) < 0) {
            throw new BusinessException("下级提卡价不能低于你的提卡价 ¥" + selfPrice + "/小时");
        }

        Agent a = new Agent();
        a.setUsername(username.trim());
        a.setPassword(encoder.encode(password));
        a.setBalance(BigDecimal.ZERO);
        // 折扣 = 提卡价 / 平台基准价，保持老字段语义（展示用）
        BigDecimal base = BigDecimal.ONE;
        Agent root = rootOf(parent);
        if (root != null && root.getUnitPrice() != null && root.getDiscount() != null
                && root.getDiscount().compareTo(BigDecimal.ZERO) > 0) {
            base = root.getUnitPrice().divide(root.getDiscount(), 4, RoundingMode.HALF_UP);
        }
        a.setDiscount(base.compareTo(BigDecimal.ZERO) > 0
                ? subUnitPrice.divide(base, 2, RoundingMode.HALF_UP)
                : BigDecimal.ONE);
        a.setUnitPrice(subUnitPrice);
        a.setEnabled(1);
        a.setMaxBatch(maxBatch == null ? 500 : maxBatch);
        a.setCanCreateType(0);
        a.setMustChangePwd(1);
        a.setDeleted(0);
        a.setParentId(parentId);
        a.setCreateBy("agent:" + parent.getUsername());
        agentMapper.insert(a);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", a.getId());
        out.put("username", a.getUsername());
        out.put("unit_price", a.getUnitPrice());
        out.put("parent_id", parentId);
        return out;
    }

    /** 给直接下级划拨额度（从自己余额扣，1:1 加到下级） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> transfer(Long agentId, Long subId, BigDecimal amount, String note) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("划拨金额必须大于 0");
        }
        // 与制卡分账保持同一加锁顺序：先锁下级（子），再锁上级（父）
        Agent sub = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getId, subId).last("FOR UPDATE"));
        if (sub == null || sub.getDeleted() != null && sub.getDeleted() == 1) {
            throw new BusinessException("下级代理不存在", 404);
        }
        Agent self = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getId, agentId).last("FOR UPDATE"));
        if (self == null) {
            throw new BusinessException("代理不存在", 404);
        }
        if (sub.getParentId() == null || !sub.getParentId().equals(agentId)) {
            throw new BusinessException("只能给自己的直接下级划拨", 403);
        }
        if (self.getBalance().compareTo(amount) < 0) {
            throw new BusinessException("余额不足：当前 ¥" + self.getBalance());
        }

        BigDecimal selfAfter = self.getBalance().subtract(amount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal subAfter = sub.getBalance().add(amount).setScale(2, RoundingMode.HALF_UP);
        self.setBalance(selfAfter);
        sub.setBalance(subAfter);
        self.setUpdateBy("agent:" + self.getUsername());
        sub.setUpdateBy("agent:" + self.getUsername());
        agentMapper.updateById(self);
        agentMapper.updateById(sub);

        String remark = note == null || note.isBlank() ? "划拨给下级「" + sub.getUsername() + "」" : note;
        AgentLedger outL = new AgentLedger();
        outL.setAgentId(agentId);
        outL.setAmount(amount.negate());
        outL.setBalanceAfter(selfAfter);
        outL.setBizType("subagent_transfer_out");
        outL.setRef("agent:" + subId);
        outL.setRemark(remark);
        outL.setOperator("agent:" + self.getUsername());
        ledgerMapper.insert(outL);

        AgentLedger inL = new AgentLedger();
        inL.setAgentId(subId);
        inL.setAmount(amount);
        inL.setBalanceAfter(subAfter);
        inL.setBizType("subagent_transfer_in");
        inL.setRef("agent:" + agentId);
        inL.setRemark("上级「" + self.getUsername() + "」划拨");
        inL.setOperator("agent:" + self.getUsername());
        ledgerMapper.insert(inL);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("amount", amount);
        out.put("balance", selfAfter);
        out.put("sub_balance", subAfter);
        return out;
    }

    /** 沿 parent 链找根代理 */
    public Agent rootOf(Agent a) {
        Agent cur = a;
        int guard = 0;
        while (cur != null && cur.getParentId() != null && guard++ < 16) {
            cur = agentMapper.selectById(cur.getParentId());
        }
        return cur;
    }

    /** 调整下级提卡价，同时保护上下两级的价格层级。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updatePrice(Long agentId, Long subId, BigDecimal unitPrice) {
        Agent self = requireEnabledActor(agentId);
        Agent sub = requireDirectChild(agentId, subId);
        BigDecimal selfPrice = billingUnitPrice(self);
        if (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("提卡价必须大于 0");
        }
        if (unitPrice.compareTo(selfPrice) < 0) {
            throw new BusinessException("下级提卡价不能低于你的提卡价 ¥" + selfPrice + "/小时");
        }

        List<Agent> children = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getParentId, subId)
                .eq(Agent::getDeleted, 0));
        BigDecimal minChildPrice = null;
        for (Agent child : children) {
            if (child.getUnitPrice() != null
                    && (minChildPrice == null || child.getUnitPrice().compareTo(minChildPrice) < 0)) {
                minChildPrice = child.getUnitPrice();
            }
        }
        if (minChildPrice != null && unitPrice.compareTo(minChildPrice) > 0) {
            throw new BusinessException("新提卡价不能高于下级代理的最低提卡价 ¥" + minChildPrice + "/小时");
        }

        sub.setUnitPrice(unitPrice);
        sub.setUpdateBy("agent:" + self.getUsername());
        agentMapper.updateById(sub);
        return Map.of("ok", true, "unit_price", unitPrice);
    }
}
