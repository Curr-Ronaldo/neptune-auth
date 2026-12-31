package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.common.PasswordPolicy;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端代理管理。
 */
@Service
public class AdminAgentService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final AgentTierService tierService;
    private final PricingScopeService pricingScope;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminAgentService(AgentMapper agentMapper, AgentCardMapper cardMapper,
                             AgentLedgerMapper ledgerMapper, AgentTierService tierService,
                             PricingScopeService pricingScope) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.ledgerMapper = ledgerMapper;
        this.tierService = tierService;
        this.pricingScope = pricingScope;
    }

    private BigDecimal defaultUnitPrice() {
        BigDecimal basePrice = pricingScope.platformBasePrice();
        return basePrice != null && basePrice.compareTo(BigDecimal.ZERO) > 0
                ? basePrice : new BigDecimal("2.0000");
    }

    /** 代理列表（支持关键词、状态筛选、分页） */
    public Map<String, Object> list(int page, int pageSize, String keyword, String status) {
        LambdaQueryWrapper<Agent> qw = new LambdaQueryWrapper<>();
        qw.isNull(Agent::getParentId);
        if (keyword != null && !keyword.isBlank()) {
            qw.like(Agent::getUsername, keyword.trim());
        }
        if ("active".equals(status)) {
            qw.eq(Agent::getEnabled, 1);
        } else if ("banned".equals(status)) {
            qw.eq(Agent::getEnabled, 0);
        }
        qw.orderByDesc(Agent::getCreateTime);

        IPage<Agent> p = agentMapper.selectPage(new Page<>(page, pageSize), qw);

        // 统计每个代理的制卡量
        List<AgentCard> allCards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .select(AgentCard::getAgentId));
        Map<Long, Long> cardCount = new LinkedHashMap<>();
        for (AgentCard c : allCards) {
            cardCount.merge(c.getAgentId(), 1L, Long::sum);
        }

        // id → 账号名，用于展示「上级代理」
        Map<Long, String> nameById = new LinkedHashMap<>();
        for (Agent a : agentMapper.selectList(new LambdaQueryWrapper<Agent>().select(Agent::getId, Agent::getUsername))) {
            nameById.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (Agent a : p.getRecords()) {
            Map<String, Object> m = toMap(a);
            m.put("cards_total", cardCount.getOrDefault(a.getId(), 0L));
            m.put("parent_name", a.getParentId() == null
                    ? null : nameById.getOrDefault(a.getParentId(), "#" + a.getParentId()));
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        return out;
    }

    /** 新增代理 */
    @Transactional
    public Map<String, Object> create(String username, String password, BigDecimal discount,
                                      BigDecimal unitPrice, BigDecimal initBalance,
                                      Integer maxBatch, Boolean canCreateType, String note) {
        if (username == null || username.isBlank()) {
            throw new BusinessException("用户名不能为空");
        }
        if (!username.trim().matches("[a-zA-Z0-9_]{6,32}")) {
            throw new BusinessException("用户名只能包含字母、数字、下划线，6-32 位");
        }
        if (password == null || password.isBlank()) {
            throw new BusinessException("初始密码不能为空");
        }
        String weakPwd = PasswordPolicy.validate(password, username.trim());
        if (weakPwd != null) {
            throw new BusinessException("初始密码：" + weakPwd);
        }
        Long exists = agentMapper.selectCount(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getUsername, username.trim()));
        if (exists != null && exists > 0) {
            throw new BusinessException("用户名「" + username.trim() + "」已存在");
        }

        BigDecimal d = discount == null ? new BigDecimal("1.00") : discount;
        if (d.compareTo(BigDecimal.ZERO) <= 0 || d.compareTo(new BigDecimal("1.00")) > 0) {
            throw new BusinessException("折扣必须在 0.01 - 1.00 之间");
        }

        Agent a = new Agent();
        a.setUsername(username.trim());
        a.setPassword(encoder.encode(password));
        a.setBalance(initBalance == null ? BigDecimal.ZERO : initBalance);
        a.setDiscount(d);
        a.setUnitPrice(unitPrice == null ? defaultUnitPrice() : unitPrice);
        a.setEnabled(1);
        a.setMaxBatch(maxBatch == null ? 500 : maxBatch);
        a.setCanCreateType(canCreateType == null || canCreateType ? 1 : 0);
        a.setMustChangePwd(1);
        a.setDeleted(0);
        a.setParentId(null);
        a.setCreateBy("admin");
        agentMapper.insert(a);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", a.getId());
        out.put("item", toMap(a));
        return out;
    }

    /** 修改折扣 */
    /** 调整上级代理（会拒绝自己/自己的下级当上级，避免成环） */
    public Map<String, Object> setParent(Long id, Long parentId) {
        Agent a = agentMapper.selectById(id);
        if (a == null || a.getDeleted() != null && a.getDeleted() == 1) {
            throw new BusinessException("代理不存在", 404);
        }
        if (parentId != null) {
            if (parentId.equals(id)) {
                throw new BusinessException("上级不能是自己");
            }
            Agent parent = agentMapper.selectById(parentId);
            if (parent == null || parent.getDeleted() != null && parent.getDeleted() == 1) {
                throw new BusinessException("上级代理不存在", 404);
            }
            // 防环：沿上级链往上走，撞到自己就拒绝
            Long cur = parent.getParentId();
            int guard = 0;
            while (cur != null && guard++ < 64) {
                if (cur.equals(id)) {
                    throw new BusinessException("不能把下级设成上级（会成环）");
                }
                Agent up = agentMapper.selectById(cur);
                cur = up == null ? null : up.getParentId();
            }
        }
        // updateById 会跳过 null 字段，清空上级必须走显式 set
        agentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Agent>()
                .eq(Agent::getId, id)
                .set(Agent::getParentId, parentId)
                .set(Agent::getUpdateBy, "admin"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("parent_id", parentId);
        return out;
    }

    /** 代理总览树：按 parent_id 组装，附带每人的制卡数与下级数 */
    public Map<String, Object> tree() {
        List<Agent> all = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getDeleted, 0)
                .orderByAsc(Agent::getId));

        Map<Long, Map<String, Long>> cardStats = new LinkedHashMap<>();
        List<Map<String, Object>> rows = cardMapper.selectMaps(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.neptune.auth.domain.entity.AgentCard>()
                        .select("agent_id AS aid", "COUNT(*) AS total",
                                "SUM(CASE WHEN status = 'unused' THEN 1 ELSE 0 END) AS unused",
                                "SUM(CASE WHEN status = 'activated' THEN 1 ELSE 0 END) AS activated",
                                "SUM(CASE WHEN status = 'expired' THEN 1 ELSE 0 END) AS expired",
                                "SUM(CASE WHEN status = 'disabled' THEN 1 ELSE 0 END) AS disabled")
                        .eq("deleted", 0)
                        .groupBy("agent_id"));
        for (Map<String, Object> r : rows) {
            Object aid = r.get("aid");
            if (!(aid instanceof Number)) continue;
            Map<String, Long> stats = new LinkedHashMap<>();
            for (String key : List.of("total", "unused", "activated", "expired", "disabled")) {
                Object value = r.get(key);
                stats.put(key, value instanceof Number ? ((Number) value).longValue() : 0L);
            }
            cardStats.put(((Number) aid).longValue(), stats);
        }

        Map<Long, Map<String, Object>> nodes = new LinkedHashMap<>();
        for (Agent a : all) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", a.getId());
            n.put("username", a.getUsername());
            n.put("enabled", a.getEnabled());
            n.put("discount", a.getDiscount());
            n.put("unit_price", a.getUnitPrice());
            n.put("balance", a.getBalance());
            n.put("manual_tier", a.getManualTier());
            n.put("total_recharge", a.getTotalRecharge());
            n.put("max_batch", a.getMaxBatch());
            n.put("create_time", a.getCreateTime());
            n.put("last_login_time", a.getLastLoginTime());
            n.put("parent_id", a.getParentId());
            n.put("is_super_admin", false);
            n.put("is_top_agent", a.getParentId() == null);
            Map<String, Long> stats = cardStats.getOrDefault(a.getId(), Map.of());
            n.put("cards", stats.getOrDefault("total", 0L));
            n.put("cards_total", stats.getOrDefault("total", 0L));
            n.put("cards_unused", stats.getOrDefault("unused", 0L));
            n.put("cards_activated", stats.getOrDefault("activated", 0L));
            n.put("cards_expired", stats.getOrDefault("expired", 0L));
            n.put("cards_disabled", stats.getOrDefault("disabled", 0L));
            n.put("children", new ArrayList<Map<String, Object>>());
            nodes.put(a.getId(), n);
        }

        List<Map<String, Object>> agentRoots = new ArrayList<>();
        for (Agent a : all) {
            Map<String, Object> n = nodes.get(a.getId());
            Map<String, Object> parent = a.getParentId() == null ? null : nodes.get(a.getParentId());
            if (parent == null || a.getId().equals(a.getParentId())) {
                agentRoots.add(n);
            } else {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> kids = (List<Map<String, Object>>) parent.get("children");
                kids.add(n);
            }
        }

        Map<String, Object> superAdminNode = new LinkedHashMap<>();
        superAdminNode.put("id", 0L);
        superAdminNode.put("username", "超级管理员");
        superAdminNode.put("enabled", 1);
        superAdminNode.put("discount", BigDecimal.ONE);
        superAdminNode.put("unit_price", BigDecimal.ZERO);
        superAdminNode.put("balance", BigDecimal.ZERO);
        superAdminNode.put("manual_tier", 0);
        superAdminNode.put("total_recharge", BigDecimal.ZERO);
        superAdminNode.put("max_batch", 0);
        superAdminNode.put("create_time", null);
        superAdminNode.put("last_login_time", null);
        superAdminNode.put("parent_id", null);
        superAdminNode.put("is_super_admin", true);
        superAdminNode.put("is_top_agent", false);
        superAdminNode.put("cards", 0L);
        superAdminNode.put("cards_total", 0L);
        superAdminNode.put("cards_unused", 0L);
        superAdminNode.put("cards_activated", 0L);
        superAdminNode.put("cards_expired", 0L);
        superAdminNode.put("cards_disabled", 0L);
        superAdminNode.put("children", agentRoots);
        List<Map<String, Object>> roots = List.of(superAdminNode);

        int maxDepth = depthOf(roots, 0);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", all.size());
        out.put("roots", roots);
        out.put("root_count", agentRoots.size());
        out.put("top_agent_count", agentRoots.size());
        out.put("max_depth", maxDepth);
        return out;
    }

    private static int depthOf(List<Map<String, Object>> nodes, int depth) {
        int max = depth;
        for (Map<String, Object> n : nodes) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> kids = (List<Map<String, Object>>) n.get("children");
            if (kids != null && !kids.isEmpty()) {
                max = Math.max(max, depthOf(kids, depth + 1));
            }
        }
        return max;
    }

    public Map<String, Object> updateDiscount(Long id, BigDecimal discount) {
        if (discount == null || discount.compareTo(BigDecimal.ZERO) <= 0
                || discount.compareTo(new BigDecimal("1.00")) > 0) {
            throw new BusinessException("折扣必须在 0.01 - 1.00 之间");
        }
        Agent a = mustGet(id);
        a.setDiscount(discount);
        a.setUpdateBy("admin");
        agentMapper.updateById(a);
        return ok(a);
    }

    /** 修改专属单价（null = 跟随平台基准） */
    public Map<String, Object> updateUnitPrice(Long id, BigDecimal unitPrice) {
        if (unitPrice != null && unitPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("单价必须大于 0");
        }
        Agent a = mustGet(id);
        a.setUnitPrice(unitPrice == null ? defaultUnitPrice() : unitPrice);
        a.setUpdateBy("admin");
        agentMapper.updateById(a);
        return ok(a);
    }

    /** 调整余额（delta 可正可负；mode=set 时直接设为 amount） */
    @Transactional
    public Map<String, Object> adjustBalance(Long id, BigDecimal amount, String mode, String note) {
        if (amount == null) {
            throw new BusinessException("请填写调整金额");
        }
        if (note == null || note.isBlank()) {
            throw new BusinessException("请填写调整原因（会记入流水）");
        }
        Agent a = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getId, id).last("FOR UPDATE"));
        if (a == null) {
            throw new BusinessException("代理不存在", 404);
        }
        BigDecimal old = a.getBalance() == null ? BigDecimal.ZERO : a.getBalance();
        BigDecimal next;
        if ("set".equals(mode)) {
            if (amount.compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("余额不能为负");
            }
            next = amount;
        } else {
            next = old.add(amount);
            if (next.compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("调整后余额不能为负（当前 " + old + "）");
            }
        }
        a.setBalance(next);
        a.setUpdateBy("admin");
        agentMapper.updateById(a);

        BigDecimal delta = next.subtract(old);
        if (delta.signum() != 0) {
            AgentLedger ledger = new AgentLedger();
            ledger.setAgentId(id);
            ledger.setAmount(delta);
            ledger.setBalanceAfter(next);
            ledger.setBizType("adjust");
            ledger.setUnitPrice(BigDecimal.ZERO);
            ledger.setRef("admin-adjust");
            ledger.setRemark(note);
            ledger.setOperator("admin");
            ledgerMapper.insert(ledger);
        }

        // 正数增量视为充值：累加 total_recharge 并检查自动升档（set 模式只校余额，不算充值）
        Map<String, Object> promoted = null;
        if (!"set".equals(mode) && amount.signum() > 0) {
            promoted = tierService.addRecharge(a, amount);
        }

        Map<String, Object> out = ok(a);
        out.put("old_balance", old);
        out.put("new_balance", next);
        out.put("note", note);
        if (promoted != null) {
            out.put("promoted", promoted);
        }
        return out;
    }

    /** 重置密码 */
    public Map<String, Object> resetPassword(Long id, String password) {
        if (password == null || password.isBlank()) {
            throw new BusinessException("新密码不能为空");
        }
        Agent a = mustGet(id);
        String weakPwd = PasswordPolicy.validate(password, a.getUsername());
        if (weakPwd != null) {
            throw new BusinessException("新密码：" + weakPwd);
        }
        a.setPassword(encoder.encode(password));
        a.setMustChangePwd(1);
        a.setUpdateBy("admin");
        agentMapper.updateById(a);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("password", password);
        return out;
    }

    /** 封禁 / 解封 */
    public Map<String, Object> setEnabled(Long id, boolean enabled) {
        Agent a = mustGet(id);
        a.setEnabled(enabled ? 1 : 0);
        a.setUpdateBy("admin");
        agentMapper.updateById(a);
        return ok(a);
    }

    /** 提升上限 / 自建类型权限 */
    public Map<String, Object> updateLimits(Long id, Integer maxBatch, Boolean canCreateType) {
        Agent a = mustGet(id);
        if (maxBatch != null) {
            if (maxBatch <= 0 || maxBatch > 100000) {
                throw new BusinessException("单批上限必须在 1 - 100000 之间");
            }
            a.setMaxBatch(maxBatch);
        }
        if (canCreateType != null) {
            a.setCanCreateType(canCreateType ? 1 : 0);
        }
        a.setUpdateBy("admin");
        agentMapper.updateById(a);
        return ok(a);
    }

    /** 删除（软删） */
    public Map<String, Object> delete(Long id) {
        Agent a = mustGet(id);
        // 名下有未过期卡则拒绝
        Long alive = cardMapper.selectCount(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getAgentId, id)
                .in(AgentCard::getStatus, "unused", "activated")
                .gt(AgentCard::getExpireTime, LocalDateTime.now()));
        if (alive != null && alive > 0) {
            throw new BusinessException("该代理名下还有 " + alive + " 张未使用或未过期的卡密，请先处理后再删除");
        }
        // deleted 是逻辑删除字段：必须用 deleteById，updateById 不会写它
        agentMapper.deleteById(id);
        return Map.of("ok", true);
    }

    // ── 工具 ────────────────────────────────────────────────────────

    private Agent mustGet(Long id) {
        Agent a = agentMapper.selectById(id);
        if (a == null) {
            throw new BusinessException("代理不存在", 404);
        }
        return a;
    }

    private Map<String, Object> ok(Agent a) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", toMap(a));
        return out;
    }

    private Map<String, Object> toMap(Agent a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("username", a.getUsername());
        m.put("balance", a.getBalance());
        m.put("discount", a.getDiscount());
        m.put("unit_price", a.getUnitPrice());
        m.put("enabled", a.getEnabled());
        m.put("max_batch", a.getMaxBatch());
        m.put("can_create_type", a.getCanCreateType());
        m.put("must_change_pwd", a.getMustChangePwd());
        m.put("total_recharge", a.getTotalRecharge());
        m.put("parent_id", a.getParentId());
        m.put("manual_tier", a.getManualTier());
        m.put("last_login_time", a.getLastLoginTime());
        m.put("last_login_ip", a.getLastLoginIp());
        m.put("create_time", a.getCreateTime());
        return m;
    }
}
