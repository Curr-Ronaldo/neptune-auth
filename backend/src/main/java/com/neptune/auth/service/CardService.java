package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentGenerateBatch;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 卡密生成与批次管理。
 *
 * 核心规则：
 *   单张扣款 = durationDays × 24 × unitPrice（单价按小时，如 ¥0.50/小时）
 *   单张点数 = durationDays × 24 × pointsPerHour（1 点/小时）
 *   批次总额 = 张数 × 单张扣款
 */
@Service
public class CardService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final AgentMapper agentMapper;
    private final AgentCardTypeMapper cardTypeMapper;
    private final AgentCardMapper cardMapper;
    private final AgentGenerateBatchMapper batchMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final LogService logService;
    private final PlatformPricingLogMapper pricingLogMapper;
    private final PricingScopeService pricingScope;
    private final ClientLoginGuardService loginGuard;
    private final AgentPermissionService permissions;
    private final ClientUserMapper userMapper;

    public CardService(AgentMapper agentMapper,
                       AgentCardTypeMapper cardTypeMapper,
                       AgentCardMapper cardMapper,
                       AgentGenerateBatchMapper batchMapper,
                       AgentLedgerMapper ledgerMapper,
                       LogService logService,
                       PlatformPricingLogMapper pricingLogMapper,
                       PricingScopeService pricingScope, ClientLoginGuardService loginGuard, AgentPermissionService permissions,
                       ClientUserMapper userMapper) {
        this.agentMapper = agentMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.cardMapper = cardMapper;
        this.batchMapper = batchMapper;
        this.ledgerMapper = ledgerMapper;
        this.logService = logService;
        this.pricingLogMapper = pricingLogMapper;
        this.pricingScope = pricingScope;
        this.loginGuard = loginGuard;
        this.permissions = permissions;
        this.userMapper = userMapper;
    }

    /** 该代理所属线的基准单价（总代理线优先，否则平台价） */
    private BigDecimal currentBasePrice(Long agentId) {
        if (pricingScope != null && agentId != null) {
            BigDecimal line = pricingScope.basePriceFor(agentId);
            if (line != null && line.compareTo(BigDecimal.ZERO) > 0) return line;
        }
        return currentBasePrice();
    }

    /** 当前平台基准单价（元/小时）：取最近一条定价日志，兜底 0.7143 */
    private BigDecimal currentBasePrice() {
        PlatformPricingLog last = pricingLogMapper.selectOne(
                new LambdaQueryWrapper<PlatformPricingLog>()
                        .orderByDesc(PlatformPricingLog::getId).last("LIMIT 1"));
        return last != null && last.getNewPrice() != null
                ? last.getNewPrice() : new BigDecimal("0.7143");
    }

    /**
     * 卡上还剩多少小时（保留两位小数）。
     *
     * 从未激活 = 面值天数（作废后恢复也按面值算）；已激活 = 到 expire_time 的剩余。
     * 不看 status，因为作废后的卡 status 是 disabled，但它的"剩余价值"仍然由激活情况决定。
     */
    private static BigDecimal hoursLeft(AgentCard c, LocalDateTime now) {
        if (c.getActivatedTime() == null) {
            return BigDecimal.valueOf(c.totalHours());
        }
        if (c.getExpireTime() == null) {
            return BigDecimal.ZERO;
        }
        long minutes = java.time.Duration.between(now, c.getExpireTime()).toMinutes();
        if (minutes <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(minutes)
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /** 解析代理当前实际计费单价：总代理按折扣结算，下级使用上级设定的单价。 */
    public static BigDecimal billingUnitPrice(Agent agent) {
        BigDecimal unitPrice = agent.getUnitPrice() == null ? BigDecimal.ZERO : agent.getUnitPrice();
        if (agent.getUsername() != null && "admin".equalsIgnoreCase(agent.getUsername())) {
            return unitPrice;
        }
        Long parentId = agent.getParentId();
        if (parentId == null || parentId <= 1L) {
            BigDecimal discount = agent.getDiscount() == null ? BigDecimal.ONE : agent.getDiscount();
            return unitPrice.multiply(discount).setScale(4, RoundingMode.HALF_UP);
        }
        return unitPrice;
    }

    /**
     * 层级分账：下级生成卡密时，逐级把差价回流给上级。
     *
     * childPrice=0.7 / parentPrice=0.5 → 上级得 (0.7-0.5)=0.2 每小时；
     * 多层则每级各得自己那一档差价，合计 = 生成者单价 − 根代理单价，平台净得根代理单价那部分。
     */
    private void shareToAncestors(Agent child, BigDecimal childPrice,
                                  BigDecimal hours, BigDecimal count, LocalDateTime now) {
        BigDecimal lower = childPrice;
        Long parentId = child.getParentId();
        int guard = 0;
        while (parentId != null && guard++ < 16) {
            Agent parent = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                    .eq(Agent::getId, parentId).last("FOR UPDATE"));
            if (parent == null) {
                break;
            }
            BigDecimal parentPrice = billingUnitPrice(parent);
            BigDecimal margin = lower.subtract(parentPrice);
            if (margin.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal amount = margin.multiply(hours).multiply(count)
                        .setScale(2, RoundingMode.HALF_UP);
                BigDecimal after = parent.getBalance().add(amount).setScale(2, RoundingMode.HALF_UP);
                parent.setBalance(after);
                parent.setUpdateBy("subagent-share");
                agentMapper.updateById(parent);

                AgentLedger l = new AgentLedger();
                l.setAgentId(parent.getId());
                l.setAmount(amount);
                l.setBalanceAfter(after);
                l.setBizType("subagent_share");
                l.setUnitPrice(parentPrice);
                l.setRef("agent:" + child.getId());
                l.setRemark("下级「" + child.getUsername() + "」制卡差价 " + margin.setScale(4, RoundingMode.HALF_UP) + "/小时");
                l.setOperator("system");
                ledgerMapper.insert(l);
            }
            lower = parentPrice;
            parentId = parent.getParentId();
        }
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

    // ── 生成卡密 ────────────────────────────────────────────────────────────

    /**
     * 批量生成卡密。
     *
     * @param agentId  代理商 ID
     * @param typeId   卡密类型 ID
     * @param count    张数
     * @return 生成的卡密码列表 + 批次信息
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generate(Long agentId, Long typeId, int count) {
        return generate(agentId, typeId, count, null);
    }

    public Map<String, Object> generate(Long agentId, Long typeId, int count, String remark) {
        return generate(agentId, typeId, count, remark, false);
    }

    /** 作者端（平台）卡密的归属代理 ID，沿用注册赠送卡密的约定 */
    private static final long PLATFORM_AGENT_ID = 1L;

    /** 作者端生成平台卡密：只允许平台卡种，不扣任何代理余额 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generatePlatform(Long typeId, int count, String remark) {
        return generateInternal(PLATFORM_AGENT_ID, typeId, count, remark, true, true);
    }

    /**
     * @param unbilled true = 作者端（超级管理员）生成：不校验余额、不扣款、不记扣费流水
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generate(Long agentId, Long typeId, int count, String remark, boolean unbilled) {
        return generateInternal(agentId, typeId, count, remark, unbilled, false);
    }

    private Map<String, Object> generateInternal(Long agentId, Long typeId, int count, String remark,
                                                 boolean unbilled, boolean platform) {
        if (count <= 0) {
            throw new BusinessException("生成张数必须大于 0");
        }

        Agent agent = null;
        int maxBatch = 500;
        if (!platform) {
            agent = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                    .eq(Agent::getId, agentId).last("FOR UPDATE"));
            if (agent == null || agent.getEnabled() == null || agent.getEnabled() != 1) {
                throw new BusinessException("代理商不存在或已停用");
            }
            maxBatch = agent.getMaxBatch() == null ? 500 : agent.getMaxBatch();
        }
        if (count > maxBatch) {
            throw new BusinessException("单批次最多 " + maxBatch + " 张");
        }

        AgentCardType type = cardTypeMapper.selectById(typeId);
        if (type == null || type.getEnabled() == null || type.getEnabled() != 1) {
            throw new BusinessException("卡密类型不存在或已停用");
        }
        if (platform) {
            if (type.getAgentId() != null && type.getAgentId() != 0) {
                throw new BusinessException("只能使用平台卡密类型");
            }
        } else if (type.getAgentId() != null && type.getAgentId() != 0
                && !type.getAgentId().equals(agentId)) {
            // 归属校验：平台公共类型（agentId=0）所有代理商可用，否则只能用自己的；
            // 作者端代生成（unbilled）同样受此限制，不能越权使用其他代理的卡种
            throw new BusinessException("无权使用该卡密类型");
        }

        Long ownerAgentId = platform ? PLATFORM_AGENT_ID : agentId;
        String operator = platform ? "admin" : "agent:" + agent.getUsername();

        // 提卡价：总代理按基准价×等级折扣结算，分代理按上级设定价结算
        BigDecimal unitPrice = platform
                ? type.getUnitPrice()
                : (agent.getUnitPrice() != null ? billingUnitPrice(agent) : type.getUnitPrice());
        int days = type.getDurationDays() == null ? 0 : type.getDurationDays();
        int extraHours = type.getDurationHours() == null ? 0 : type.getDurationHours();
        long totalHours = days * 24L + extraHours;
        if (totalHours <= 0) {
            throw new BusinessException("卡密有效期必须大于 0");
        }
        if (!platform && (unitPrice == null || unitPrice.compareTo(BigDecimal.ZERO) <= 0)) {
            throw new BusinessException("计费单价异常，无法生成卡密");
        }
        BigDecimal pointsPerHour = type.getPointsPerDay() == null ? BigDecimal.ONE : type.getPointsPerDay();

        // 统一按小时计价：总有效期小时数
        BigDecimal hours = BigDecimal.valueOf(totalHours);
        BigDecimal perCardAmount = unitPrice.multiply(hours)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalAmount = perCardAmount.multiply(BigDecimal.valueOf(count))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal perCardPoints = pointsPerHour.multiply(hours)
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal balanceAfter = platform || agent.getBalance() == null
                ? BigDecimal.ZERO : agent.getBalance();
        if (!unbilled) {
            if (balanceAfter.compareTo(totalAmount) < 0) {
                throw new BusinessException("余额不足：需要 ¥" + totalAmount + "，当前 ¥" + balanceAfter);
            }
            // 1. 扣款（作者端生成不扣）
            balanceAfter = balanceAfter.subtract(totalAmount).setScale(2, RoundingMode.HALF_UP);
            agent.setBalance(balanceAfter);
            agent.setUpdateBy("agent:" + agent.getUsername());
            agentMapper.updateById(agent);
        }

        // 2. 批次
        String batchId = "batch_" + randomHex(8).toLowerCase(Locale.ROOT);
        AgentGenerateBatch batch = new AgentGenerateBatch();
        batch.setBatchId(batchId);
        batch.setAgentId(ownerAgentId);
        batch.setCardTypeId(typeId);
        batch.setTypeName(type.getName());
        batch.setCards(count);
        batch.setDaysEach(days);
        batch.setHoursEach(extraHours);
        batch.setUnitPrice(unitPrice);
        batch.setAmount(totalAmount);
        batch.setRemark(remark == null || remark.isBlank() ? null : remark.trim());
        batch.setCreateBy(operator);
        batchMapper.insert(batch);

        // 3. 卡密
        List<String> codes = new ArrayList<>(count);
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < count; i++) {
            String code = type.getPrefix() + "-" + randomHex(16);
            AgentCard card = new AgentCard();
            card.setCardTypeId(typeId);
            card.setAgentId(ownerAgentId);
            card.setCode(code);
            card.setStatus("unused");
            card.setBatchId(batchId);
            card.setDurationDays(days);
            card.setDurationHours(extraHours);
            card.setUnitPrice(unitPrice);
            card.setPointsCost(perCardPoints);
            card.setMachineCode("");
            card.setRedeemedCount(0);
            card.setCreateBy(operator);
            card.setCreateTime(now);
            cardMapper.insert(card);
            codes.add(code);
        }

        // 4. 流水
        // 上级分账：下级生成卡时，把「下级单价 − 上级单价」的差额回流给每一级上级
        // 例：平台 0.5 → 总代理 0.5 → 分代理 0.7，分代理生成 1 小时卡：分代理扣 0.7，总代理得 0.2，平台净得 0.5
        // 作者端代生成（unbilled）不扣任何人余额，也不能给上级分账
        if (!platform && !unbilled) {
            shareToAncestors(agent, unitPrice, hours, BigDecimal.valueOf(count), now);
        }

        if (!unbilled) {
            AgentLedger ledger = new AgentLedger();
            ledger.setAgentId(ownerAgentId);
            ledger.setAmount(totalAmount.negate());
            ledger.setBalanceAfter(balanceAfter);
            ledger.setBizType("generate");
            ledger.setUnitPrice(unitPrice);
            ledger.setRef(batchId);
            ledger.setRemark("生成 " + count + " 张「" + type.getName() + "」");
            ledger.setOperator(operator);
            ledgerMapper.insert(ledger);
        }

        logService.write(unbilled ? "admin" : "agent", "generate", "info",
                "生成 " + count + " 张「" + type.getName() + "」"
                        + (unbilled ? "（作者端生成，不扣代理余额）" : "，扣款 ¥" + totalAmount),
                unbilled ? "admin" : operator, "");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batch_id", batchId);
        result.put("cards", count);
        result.put("days_each", days);
        result.put("hours_each", extraHours);
        result.put("total_hours", totalHours);
        result.put("unit_price", unitPrice);
        result.put("amount", totalAmount);
        result.put("unbilled", unbilled);
        result.put("balance", balanceAfter);
        result.put("codes", codes);
        return result;
    }

    // ── 批次列表 ────────────────────────────────────────────────────────────

    public Map<String, Object> listBatches(Long agentId, int page, int pageSize) {
        return listBatches(agentId, page, pageSize, null, null);
    }

    /**
     * 批次列表。
     *
     * @param days   时间范围（1=今日 / 7 / 30 / null=全部）
     * @param typeId 卡种过滤（null=全部）
     */
    public Map<String, Object> listBatches(Long agentId, int page, int pageSize,
                                           Integer days, Long typeId) {
        return listBatches(agentId, page, pageSize, days, typeId, null);
    }

    /** 批次列表（可按批次号精确/前缀筛选，供"从卡密跳到同批次"用） */
    public Map<String, Object> listBatches(Long agentId, int page, int pageSize,
                                           Integer days, Long typeId, String batchId) {
        Page<AgentGenerateBatch> p = new Page<>(page, pageSize);
        // agentId=null 表示全网（管理端视角）
        LambdaQueryWrapper<AgentGenerateBatch> q = new LambdaQueryWrapper<>();
        if (agentId != null) {
            q.eq(AgentGenerateBatch::getAgentId, agentId);
        }
        q.orderByDesc(AgentGenerateBatch::getCreateTime);
        if (days != null && days > 0) {
            q.ge(AgentGenerateBatch::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        if (typeId != null) {
            q.eq(AgentGenerateBatch::getCardTypeId, typeId);
        }
        if (batchId != null && !batchId.isBlank()) {
            // 精确或前缀匹配（点卡密里的批次号时能命中）
            q.likeRight(AgentGenerateBatch::getBatchId, batchId.trim());
        }
        Page<AgentGenerateBatch> result = batchMapper.selectPage(p, q);

        List<Map<String, Object>> items = new ArrayList<>();
        int pageCards = 0;
        int pageUnused = 0;
        BigDecimal pageAmount = BigDecimal.ZERO;

        for (AgentGenerateBatch b : result.getRecords()) {
            // 统计本批各状态数量
            Map<String, Long> stat = countByStatus(b.getBatchId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("batch_id", b.getBatchId());
            m.put("cards", b.getCards());
            m.put("days_each", b.getDaysEach());
            m.put("hours_each", b.getHoursEach());
            m.put("amount", b.getAmount());
            m.put("unit_price", b.getUnitPrice());
            m.put("card_type_id", b.getCardTypeId());
            m.put("card_type_name", b.getTypeName());
            m.put("remark", b.getRemark());
            m.put("unused", stat.getOrDefault("unused", 0L));
            m.put("activated", stat.getOrDefault("activated", 0L));
            m.put("expiring", stat.getOrDefault("expiring", 0L));
            m.put("expired", stat.getOrDefault("expired", 0L));
            m.put("disabled", stat.getOrDefault("disabled", 0L));
            m.put("created_at", b.getCreateTime());
            items.add(m);

            pageCards += b.getCards() == null ? 0 : b.getCards();
            pageUnused += stat.getOrDefault("unused", 0L).intValue();
            if (b.getAmount() != null) {
                pageAmount = pageAmount.add(b.getAmount());
            }
        }

        // 顶部三张统计卡
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total_batches", result.getTotal());
        summary.put("page_cards", pageCards);
        summary.put("page_unused", pageUnused);
        summary.put("page_amount", pageAmount.setScale(2, RoundingMode.HALF_UP));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("summary", summary);
        return out;
    }

    /** 按批次统计状态：activated 里 3 天内到期的算 expiring */
    private Map<String, Long> countByStatus(String batchId) {
        List<AgentCard> cards = cardMapper.selectList(
                new LambdaQueryWrapper<AgentCard>().eq(AgentCard::getBatchId, batchId));
        LocalDateTime soon = LocalDateTime.now().plusDays(3);
        Map<String, Long> stat = new LinkedHashMap<>();
        for (AgentCard c : cards) {
            String s = Integer.valueOf(1).equals(c.getLoginGuardLocked()) ? "disabled" : c.getStatus();
            if ("activated".equals(s) && c.getExpireTime() != null
                    && c.getExpireTime().isBefore(soon)) {
                s = "expiring";
            }
            stat.merge(s, 1L, Long::sum);
        }
        return stat;
    }

    // ── 卡密列表 ────────────────────────────────────────────────────────────

    public Map<String, Object> listCards(Long agentId, int page, int pageSize,
                                         Long typeId, String status, String keyword) {
        return listCards(agentId, page, pageSize, typeId, status, keyword, null);
    }

    public Map<String, Object> listCards(Long agentId, int page, int pageSize,
                                         Long typeId, String status, String keyword, String batchId) {
        return listCards(agentId, page, pageSize, typeId, status, keyword, batchId, null, null);
    }

    public Map<String, Object> listCards(Long agentId, int page, int pageSize,
                                         Long typeId, String status, String keyword, String batchId,
                                         LocalDate createdFrom, LocalDate createdTo) {
        return listCards(agentId, page, pageSize, typeId, status, keyword, batchId, createdFrom, createdTo, "self", null);
    }

    public Map<String, Object> listCards(Long agentId, int page, int pageSize,
                                         Long typeId, String status, String keyword, String batchId,
                                         LocalDate createdFrom, LocalDate createdTo, String scope, Long targetAgentId) {
        if (scope != null && !scope.isBlank() && !"self".equals(scope) && !"line".equals(scope)) {
            throw new BusinessException("scope 仅支持 self 或 line");
        }
        Map<Long, String> agentNames = new LinkedHashMap<>();
        List<Agent> allAgents = agentMapper.selectList(null);
        for (Agent a : allAgents) agentNames.put(a.getId(), a.getUsername());
        Set<Long> ownerIds = null;
        if (agentId != null) {
            ownerIds = new LinkedHashSet<>();
            ownerIds.add(agentId);
            if (targetAgentId != null) {
                if (!loginGuard.isSelfOrAncestor(agentId, targetAgentId)) {
                    throw new BusinessException("仅可查看自己及下级代理卡密", 403);
                }
                ownerIds.clear();
                ownerIds.add(targetAgentId);
            } else if ("line".equals(scope)) {
                boolean added;
                do {
                    added = false;
                    for (Agent a : allAgents) {
                        if (a.getParentId() != null && ownerIds.contains(a.getParentId())) {
                            added |= ownerIds.add(a.getId());
                        }
                    }
                } while (added);
            }
        }
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new BusinessException("开始日期不能晚于结束日期");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime createdFromTime = createdFrom == null ? null : createdFrom.atStartOfDay();
        LocalDateTime createdUntil = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay();
        Page<AgentCard> p = new Page<>(page, pageSize);
        // 默认只查自己；line 包含全部下级，精准目标始终受所属线校验。
        LambdaQueryWrapper<AgentCard> q = new LambdaQueryWrapper<>();
        if (ownerIds != null) q.in(AgentCard::getAgentId, ownerIds);
        q.orderByDesc(AgentCard::getCreateTime);
        if (typeId != null) {
            q.eq(AgentCard::getCardTypeId, typeId);
        }
        if (status != null && !status.isBlank()) {
            if ("expiring".equals(status)) {
                q.eq(AgentCard::getStatus, "activated")
                        .gt(AgentCard::getExpireTime, now)
                        .le(AgentCard::getExpireTime, now.plusDays(3));
            } else {
                q.eq(AgentCard::getStatus, status);
            }
        }
        if (keyword != null && !keyword.isBlank()) {
            q.like(AgentCard::getCode, keyword.trim());
        }
        if (batchId != null && !batchId.isBlank()) {
            q.eq(AgentCard::getBatchId, batchId.trim());
        }
        if (createdFromTime != null) q.ge(AgentCard::getCreateTime, createdFromTime);
        if (createdUntil != null) q.lt(AgentCard::getCreateTime, createdUntil);
        Page<AgentCard> result = cardMapper.selectPage(p, q);

        // 预取类型名，避免 N+1
        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AgentCardType t : cardTypeMapper.selectList(null)) {
            typeNames.put(t.getId(), t.getName());
        }

        boolean allowUnlock = agentId != null && permissions.has(agentId, "cards:enable");
        boolean allowDisable = agentId != null && permissions.has(agentId, "cards:disable");
        // 兑换到这些卡密的用户 id → 用户名，一次查出，避免 N+1
        Map<Long, String> userNames = new LinkedHashMap<>();
        Set<Long> userIds = new LinkedHashSet<>();
        for (AgentCard c : result.getRecords()) {
            if (c.getUserId() != null) userIds.add(c.getUserId());
        }
        if (!userIds.isEmpty()) {
            List<ClientUser> rows = userMapper.selectBatchIds(userIds);
            if (rows != null) {
                for (ClientUser u : rows) {
                    userNames.put(u.getId(), u.getUsername());
                }
            }
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCard c : result.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("agent_id", c.getAgentId());
            m.put("agent_name", platformLabel(agentNames, c.getAgentId()));
            m.put("can_unlock", allowUnlock && loginGuard.canUnlock(agentId, c));
            m.put("can_disable", allowDisable && !Integer.valueOf(1).equals(c.getLoginGuardLocked())
                    && !"disabled".equals(c.getStatus()) && !"void".equals(c.getStatus())
                    && loginGuard.isSelfOrAncestor(agentId, c.getAgentId()));
            m.put("card_type_id", c.getCardTypeId());
            m.put("type_name", typeNames.getOrDefault(c.getCardTypeId(), ""));
            m.put("status", effectiveStatus(c, now));
            m.put("batch_id", c.getBatchId());
            m.put("duration_days", c.getDurationDays());
            m.put("duration_hours", c.getDurationHours());
            m.put("unit_price", c.getUnitPrice());
            m.put("points_cost", c.getPointsCost());
            m.put("machine_code", c.getMachineCode());
            m.put("redeemed_count", c.getRedeemedCount());
            m.put("user_id", c.getUserId());
            m.put("user_name", c.getUserId() == null ? null : userNames.get(c.getUserId()));
            m.put("activated_at", c.getActivatedTime());
            m.put("expire_at", c.getExpireTime());
            m.put("last_redeem_at", c.getLastRedeemTime());
            m.put("disabled_reason", c.getDisabledReason());
            m.put("disabled_by", c.getDisabledBy());
            m.put("disabled_by_agent_id", c.getDisabledByAgentId());
            m.put("disabled_by_admin_id", c.getDisabledByAdminId());
            m.put("login_guard_locked", c.getLoginGuardLocked());
            m.put("login_guard_reason", c.getLoginGuardReason());
            m.put("login_guard_by", c.getLoginGuardBy());
            m.put("created_at", c.getCreateTime());

            // 剩余时长与剩余价值（前端进度条 / 退款估算用）
            BigDecimal remainHours;
            if (c.getActivatedTime() == null) {
                remainHours = BigDecimal.valueOf(c.totalHours());
            } else if (c.getExpireTime() != null) {
                long minutes = java.time.Duration.between(now, c.getExpireTime()).toMinutes();
                remainHours = minutes <= 0 ? BigDecimal.ZERO
                        : BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
            } else {
                remainHours = BigDecimal.ZERO;
            }
            long remainDays = remainHours.divide(BigDecimal.valueOf(24), 0, RoundingMode.DOWN).longValue();
            m.put("remain_days", remainDays);
            m.put("remain_hours", remainHours);
            // 剩余价值 = 剩余小时数 × 每小时单价
            java.math.BigDecimal residual = c.getUnitPrice() == null
                    ? java.math.BigDecimal.ZERO
                    : c.getUnitPrice().multiply(remainHours)
                        .setScale(2, java.math.RoundingMode.HALF_UP);
            m.put("residual_value", residual);
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", result.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        if (ownerIds == null || ownerIds.size() == 1) {
            Long summaryOwner = ownerIds == null ? null : ownerIds.iterator().next();
            out.put("summary", cardMapper.cardStatusSummary(summaryOwner, createdFromTime, createdUntil, now));
        } else {
            Map<String, Object> summary = new LinkedHashMap<>();
            for (Long ownerId : ownerIds) {
                Map<String, Object> part = cardMapper.cardStatusSummary(ownerId, createdFromTime, createdUntil, now);
                if (part == null) continue;
                for (Map.Entry<String, Object> entry : part.entrySet()) {
                    if (entry.getValue() instanceof Number value) {
                        BigDecimal previous = (BigDecimal) summary.getOrDefault(entry.getKey(), BigDecimal.ZERO);
                        summary.put(entry.getKey(), previous.add(new BigDecimal(value.toString())));
                    }
                }
            }
            out.put("summary", summary);
        }
        return out;
    }

    /** 已激活但过了到期时间 -> 展示为 expired */
    private String effectiveStatus(AgentCard card, LocalDateTime now) {
        if (Integer.valueOf(1).equals(card.getLoginGuardLocked())) return "disabled";
        if ("activated".equals(card.getStatus())
                && card.getExpireTime() != null
                && card.getExpireTime().isBefore(now)) {
            return "expired";
        }
        return card.getStatus();
    }

    // ── 批量操作 ────────────────────────────────────────────────────────────

    /**
     * 批量作废 / 恢复 / 删除。
     *
     * @param action disable 作废（unused 按面值退回余额） / enable 恢复 / delete 删除
     */
    /**
     * 批量作废 / 恢复 / 删除。
     *
     * 钱的处理：
     *   作废 = 立刻退回余额，按**卡上快照单价**（作废当时的价格）算，未激活按面值、已激活按剩余小时
     *   恢复 = 按**当前平台基准价 × 代理折扣**重新扣费（平台涨价就要补差价），余额不足整批回滚
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> batchAction(Long agentId, List<Long> ids, String action) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException("请先勾选卡密");
        }
        if (ids.size() > 500) {
            throw new BusinessException("单次最多处理 500 张");
        }

        Agent agent = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getId, agentId).last("FOR UPDATE"));
        if (agent == null) {
            throw new BusinessException("代理商不存在", 404);
        }

        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .in(AgentCard::getId, ids).orderByAsc(AgentCard::getId).last("FOR UPDATE"));
        for (AgentCard c : cards) {
            if (c.getAgentId() != null && c.getAgentId().equals(agentId)
                    && "agent-ban".equals(c.getDisabledBy())) {
                throw new BusinessException("请通过专用手动解封接口恢复", 403);
            }
            if (c.getAgentId() != null && c.getAgentId().equals(agentId)
                    && Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                throw new BusinessException("请通过所属代理登录频率解封接口恢复");
            }
            if (c.getAgentId() != null && c.getAgentId().equals(agentId)
                    && "enable".equals(action) && "disabled".equals(c.getStatus())
                    && (!"agent".equals(c.getDisabledBy()) || c.getDisabledByAgentId() == null
                    || !agentId.equals(c.getDisabledByAgentId()))) {
                throw new BusinessException("请由封卡代理或其上级通过专用解封接口恢复", 403);
            }
        }
        if ("delete".equals(action)) {
            for (AgentCard c : cards) {
                if (c.getAgentId() != null && c.getAgentId().equals(agentId)
                        && c.getActivatedTime() != null) {
                    throw new BusinessException("已激活卡密不可删除，请使用作废退回余额");
                }
            }
        }
        int affected = 0;
        BigDecimal refundTotal = BigDecimal.ZERO;
        BigDecimal costTotal = BigDecimal.ZERO;
        LocalDateTime now = LocalDateTime.now();
        BigDecimal discount = agent.getDiscount() == null ? BigDecimal.ONE : agent.getDiscount();
        // 恢复时的计费单价：当前平台基准价 × 代理折扣（生成时用的是卡种单价快照，两者可能不同）
        BigDecimal resumeUnitPrice = currentBasePrice(agentId).multiply(discount)
                .setScale(4, RoundingMode.HALF_UP);

        for (AgentCard c : cards) {
            if (c.getAgentId() == null || !c.getAgentId().equals(agentId)) {
                continue;  // 只处理自己的卡
            }

            switch (action) {
                case "disable" -> {
                    if ("disabled".equals(c.getStatus())) {
                        continue;
                    }
                    // 作废即刻退款：按卡上单价快照（作废当时的价格）算剩余价值
                    BigDecimal hours = hoursLeft(c, now);
                    if (hours.compareTo(BigDecimal.ZERO) > 0) {
                        BigDecimal unit = c.getUnitPrice() != null ? c.getUnitPrice() : resumeUnitPrice;
                        refundTotal = refundTotal.add(unit.multiply(hours)
                                .setScale(2, RoundingMode.HALF_UP));
                    }
                    c.setStatus("disabled");
                    c.setDisabledReason("代理手动作废");
                    c.setDisabledBy("agent");
                    c.setDisabledByAgentId(agentId);
                    c.setDisabledByAdminId(null);
                    c.setUpdateBy("agent:" + agent.getUsername());
                    cardMapper.updateById(c);
                    affected++;
                }
                case "enable" -> {
                    if (!"disabled".equals(c.getStatus())) {
                        continue;
                    }
                    // 恢复按当前平台基准价重新计费：涨价要补差价；
                    // 若当前价低于卡上快照（平台降价），仍按快照收，避免"作废退高价、恢复扣低价"白赚差价
                    BigDecimal hours = hoursLeft(c, now);
                    if (hours.compareTo(BigDecimal.ZERO) > 0) {
                        BigDecimal snapshot = c.getUnitPrice() != null ? c.getUnitPrice() : BigDecimal.ZERO;
                        BigDecimal unit = resumeUnitPrice.max(snapshot);
                        costTotal = costTotal.add(unit.multiply(hours)
                                .setScale(2, RoundingMode.HALF_UP));
                    }
                    // 未激活过回 unused，否则回 activated
                    c.setStatus(c.getActivatedTime() == null ? "unused" : "activated");
                    c.setDisabledReason(null);
                    c.setDisabledBy(null);
                    c.setDisabledByAgentId(null);
                    c.setDisabledByAdminId(null);
                    c.setUpdateBy("agent:" + agent.getUsername());
                    cardMapper.updateById(c);
                    affected++;
                }
                case "delete" -> {
                    boolean alreadyRefunded = "disabled".equals(c.getStatus())
                            && ("agent".equals(c.getDisabledBy())
                            || (c.getDisabledBy() == null && "代理手动作废".equals(c.getDisabledReason())));
                    if (!alreadyRefunded) {
                        BigDecimal hours = hoursLeft(c, now);
                        if (hours.compareTo(BigDecimal.ZERO) > 0) {
                            BigDecimal unit = c.getUnitPrice() != null ? c.getUnitPrice() : resumeUnitPrice;
                            refundTotal = refundTotal.add(unit.multiply(hours)
                                    .setScale(2, RoundingMode.HALF_UP));
                        }
                    }
                    cardMapper.deleteById(c.getId());
                    affected++;
                }
                default -> throw new BusinessException("不支持的操作：" + action);
            }
        }

        // 恢复要先付得起：退款到账后仍不足就整批回滚
        BigDecimal payable = agent.getBalance().add(refundTotal);
        if (costTotal.compareTo(BigDecimal.ZERO) > 0 && payable.compareTo(costTotal) < 0) {
            throw new BusinessException("余额不足：恢复需要 ¥" + costTotal
                    + "，当前 ¥" + agent.getBalance()
                    + (refundTotal.compareTo(BigDecimal.ZERO) > 0 ? "（含本次退款 ¥" + refundTotal + "）" : ""));
        }

        BigDecimal balanceAfter = payable.subtract(costTotal).setScale(2, RoundingMode.HALF_UP);
        if (refundTotal.compareTo(BigDecimal.ZERO) > 0 || costTotal.compareTo(BigDecimal.ZERO) > 0) {
            agent.setBalance(balanceAfter);
            agent.setUpdateBy("agent:" + agent.getUsername());
            agentMapper.updateById(agent);
        }

        if (refundTotal.compareTo(BigDecimal.ZERO) > 0) {
            AgentLedger ledger = new AgentLedger();
            ledger.setAgentId(agentId);
            ledger.setAmount(refundTotal);
            ledger.setBalanceAfter(balanceAfter);
            ledger.setBizType("refund");
            ledger.setUnitPrice(agent.getUnitPrice());
            ledger.setRef("batch-action");
            ledger.setRemark("delete".equals(action)
                    ? "删除未激活卡密 " + affected + " 张，按规则退回未退款价值"
                    : "作废 " + affected + " 张卡密，按作废时价格退回");
            ledger.setOperator("agent:" + agent.getUsername());
            ledgerMapper.insert(ledger);
        }

        if (costTotal.compareTo(BigDecimal.ZERO) > 0) {
            AgentLedger ledger = new AgentLedger();
            ledger.setAgentId(agentId);
            ledger.setAmount(costTotal.negate());
            ledger.setBalanceAfter(balanceAfter);
            ledger.setBizType("resume");
            ledger.setUnitPrice(resumeUnitPrice);
            ledger.setRef("batch-action");
            ledger.setRemark("恢复 " + affected + " 张卡密，按当前平台基准价重新计费");
            ledger.setOperator("agent:" + agent.getUsername());
            ledgerMapper.insert(ledger);
        }

        logService.write("agent", "card-" + action, "info",
                "批量" + ("disable".equals(action) ? "作废" : "enable".equals(action) ? "恢复" : "删除")
                        + " " + affected + " 张卡密"
                        + (refundTotal.compareTo(BigDecimal.ZERO) > 0 ? "，退款 ¥" + refundTotal : "")
                        + (costTotal.compareTo(BigDecimal.ZERO) > 0 ? "，扣费 ¥" + costTotal : ""),
                "agent:" + agent.getUsername(), "");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("affected", affected);
        out.put("refund", refundTotal);
        out.put("resume_cost", costTotal);
        out.put("resume_unit_price", resumeUnitPrice);
        out.put("balance", balanceAfter);
        return out;
    }

    /** 与作者端平台卡约定一致：不存在代理记录的平台卡（agent_id=1）统一显示为「平台」 */
    private static String platformLabel(Map<Long, String> agents, Long agentId) {
        if (agentId == null || agentId == 0L) return "平台";
        String name = agents.get(agentId);
        if (name != null) return name;
        return agentId == PLATFORM_AGENT_ID ? "平台" : "#" + agentId;
    }
}
