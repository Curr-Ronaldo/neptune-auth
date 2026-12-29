package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentLedger;
import com.neptune.auth.domain.entity.AgentRechargeCode;
import com.neptune.auth.domain.entity.PlatformCampaign;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentLineMapper;
import com.neptune.auth.mapper.PlatformCampaignMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 管理端：定价、折扣活动、充值码、资金结算。
 */
@Service
public class AdminPricingService {

    private final AgentMapper agentMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final AgentRechargeCodeMapper codeMapper;
    private final PlatformPricingLogMapper pricingLogMapper;
    private final PlatformCampaignMapper campaignMapper;
    private final AgentCardTypeMapper cardTypeMapper;
    private final AgentLineMapper agentLineMapper;
    private final SecureRandom rnd = new SecureRandom();

    public AdminPricingService(AgentMapper agentMapper,
                               AgentLedgerMapper ledgerMapper,
                               AgentRechargeCodeMapper codeMapper,
                               PlatformPricingLogMapper pricingLogMapper,
                               PlatformCampaignMapper campaignMapper,
                               AgentCardTypeMapper cardTypeMapper,
                               AgentLineMapper agentLineMapper) {
        this.agentMapper = agentMapper;
        this.ledgerMapper = ledgerMapper;
        this.codeMapper = codeMapper;
        this.pricingLogMapper = pricingLogMapper;
        this.campaignMapper = campaignMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.agentLineMapper = agentLineMapper;
    }

    // ══ 平台基准单价 ══════════════════════════════════════════════

    /** 当前基准价：取最近一条定价日志，否则用代理表默认值 */
    public Map<String, Object> pricing() {
        PlatformPricingLog last = pricingLogMapper.selectOne(
                new LambdaQueryWrapper<PlatformPricingLog>()
                        .orderByDesc(PlatformPricingLog::getId).last("LIMIT 1"));

        BigDecimal basePrice = last != null ? last.getNewPrice() : new BigDecimal("0.7143");

        List<Agent> agents = directAgents();
        List<Map<String, Object>> preview = new ArrayList<>();
        for (Agent a : agents) {
            BigDecimal discount = a.getDiscount() == null ? BigDecimal.ONE : a.getDiscount();
            BigDecimal currentPay = a.getUnitPrice() == null
                    ? BigDecimal.ZERO : a.getUnitPrice().multiply(discount);
            BigDecimal newPay = basePrice.multiply(discount);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("username", a.getUsername());
            m.put("discount", discount);
            m.put("current_unit_price", a.getUnitPrice());
            m.put("current_pay", currentPay.setScale(4, RoundingMode.HALF_UP));
            m.put("new_pay", newPay.setScale(4, RoundingMode.HALF_UP));
            preview.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("base_price", basePrice);
        out.put("base_price_per_day", basePrice.multiply(BigDecimal.valueOf(24)).setScale(4, RoundingMode.HALF_UP));
        out.put("agents", preview);
        return out;
    }

    /** 调整基准价 */
    @Transactional
    public Map<String, Object> setPricing(BigDecimal newPrice,
                                          Long adminId, String adminName, String note) {
        if (newPrice == null || newPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("单价必须大于 0");
        }
        PlatformPricingLog last = pricingLogMapper.selectOne(
                new LambdaQueryWrapper<PlatformPricingLog>()
                        .orderByDesc(PlatformPricingLog::getId).last("LIMIT 1"));
        BigDecimal oldPrice = last != null && last.getNewPrice() != null
                && last.getNewPrice().compareTo(BigDecimal.ZERO) > 0
                ? last.getNewPrice() : new BigDecimal("0.7143");

        PlatformPricingLog log = new PlatformPricingLog();
        log.setOldPrice(oldPrice);
        log.setNewPrice(newPrice);
        log.setEffectiveAt(LocalDateTime.now());
        log.setAdminId(adminId);
        log.setAdminName(adminName);
        log.setNote(note);
        pricingLogMapper.insert(log);

        int syncedAgents = 0;
        int syncedLines = 0;
        int syncedCardTypes = 0;
        BigDecimal ratio = newPrice.divide(oldPrice, 12, RoundingMode.HALF_UP);

        // 价格线以平台价为比例基准，保留总代理设置的线溢价。
        Map<Long, BigDecimal> linePrices = new LinkedHashMap<>();
        for (var line : agentLineMapper.selectList(null)) {
            if (line.getBaseUnitPrice() == null) continue;
            BigDecimal updatedPrice = scalePrice(line.getBaseUnitPrice(), ratio);
            line.setBaseUnitPrice(updatedPrice);
            line.setUpdateBy("admin:platform-pricing");
            agentLineMapper.updateById(line);
            linePrices.put(line.getRootAgentId(), updatedPrice);
            syncedLines++;
        }

        Agent superAdmin = agentMapper.selectOne(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getUsername, "admin").last("LIMIT 1"));
        Long superAdminId = superAdmin == null ? null : superAdmin.getId();
        for (Agent agent : agentMapper.selectList(null)) {
            if (agent.getUnitPrice() == null) continue;
            boolean topLevel = agent.getParentId() == null
                    || (superAdminId != null && superAdminId.equals(agent.getParentId()));
            if (topLevel) {
                agent.setUnitPrice(linePrices.getOrDefault(agent.getId(), newPrice));
            } else {
                agent.setUnitPrice(scalePrice(agent.getUnitPrice(), ratio));
            }
            agent.setUpdateBy("admin:platform-pricing");
            agentMapper.updateById(agent);
            syncedAgents++;
        }

        // 卡种当前单价与划线原价同步缩放；已生成卡密、批次和流水保留历史快照。
        for (var type : cardTypeMapper.selectList(null)) {
            boolean changed = false;
            if (type.getUnitPrice() != null) {
                type.setUnitPrice(scalePrice(type.getUnitPrice(), ratio));
                changed = true;
            }
            if (type.getOriginalPrice() != null) {
                type.setOriginalPrice(scalePrice(type.getOriginalPrice(), ratio));
                changed = true;
            }
            if (changed) {
                type.setUpdateBy("admin:platform-pricing");
                cardTypeMapper.updateById(type);
                syncedCardTypes++;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("old_price", oldPrice);
        out.put("new_price", newPrice);
        out.put("synced_agents", syncedAgents);
        out.put("synced_lines", syncedLines);
        out.put("synced_card_types", syncedCardTypes);
        return out;
    }

    private static BigDecimal scalePrice(BigDecimal price, BigDecimal ratio) {
        return price.multiply(ratio).setScale(4, RoundingMode.HALF_UP);
    }

    /** 价格变更历史 */
    public Map<String, Object> pricingHistory() {
        List<PlatformPricingLog> logs = pricingLogMapper.selectList(
                new LambdaQueryWrapper<PlatformPricingLog>()
                        .orderByDesc(PlatformPricingLog::getId).last("LIMIT 100"));
        List<Map<String, Object>> items = new ArrayList<>();
        for (PlatformPricingLog l : logs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("old_price", l.getOldPrice());
            m.put("new_price", l.getNewPrice());
            m.put("effective_at", l.getEffectiveAt());
            m.put("admin_name", l.getAdminName());
            m.put("note", l.getNote());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }
        return Map.of("items", items);
    }

    // ══ 折扣活动 ══════════════════════════════════════════════════

    public Map<String, Object> campaigns() {
        List<PlatformCampaign> all = campaignMapper.selectList(
                new LambdaQueryWrapper<PlatformCampaign>().orderByDesc(PlatformCampaign::getId));
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> items = new ArrayList<>();
        for (PlatformCampaign c : all) {
            String status;
            if (c.getEnabled() == null || c.getEnabled() != 1) status = "disabled";
            else if (c.getStartTime() != null && now.isBefore(c.getStartTime())) status = "pending";
            else if (c.getEndTime() != null && now.isAfter(c.getEndTime())) status = "ended";
            else status = "running";

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("name", c.getName());
            m.put("discount", c.getDiscount());
            m.put("scope", c.getScope());
            m.put("scope_value", c.getScopeValue());
            m.put("start_time", c.getStartTime());
            m.put("end_time", c.getEndTime());
            m.put("enabled", c.getEnabled());
            m.put("status", status);
            m.put("note", c.getNote());
            items.add(m);
        }
        return Map.of("items", items);
    }

    public Map<String, Object> saveCampaign(Long id, String name, BigDecimal discount,
                                            String scope, String scopeValue,
                                            String startTime, String endTime,
                                            Boolean enabled, String note, Long adminId) {
        if (name == null || name.isBlank()) throw new BusinessException("请填写活动名称");
        if (discount == null || discount.compareTo(BigDecimal.ZERO) <= 0
                || discount.compareTo(BigDecimal.ONE) > 0) {
            throw new BusinessException("折扣必须在 0.01 - 1.00 之间");
        }
        PlatformCampaign c = id == null ? new PlatformCampaign() : campaignMapper.selectById(id);
        if (c == null) throw new BusinessException("活动不存在", 404);

        c.setName(name.trim());
        c.setDiscount(discount);
        c.setScope(scope == null || scope.isBlank() ? "all" : scope);
        c.setScopeValue(scopeValue);
        c.setStartTime(parseTime(startTime));
        c.setEndTime(parseTime(endTime));
        c.setEnabled(enabled == null || enabled ? 1 : 0);
        c.setNote(note);
        c.setAdminId(adminId);

        if (id == null) campaignMapper.insert(c);
        else campaignMapper.updateById(c);

        return Map.of("ok", true, "id", c.getId());
    }

    public Map<String, Object> toggleCampaign(Long id, boolean enabled) {
        PlatformCampaign c = campaignMapper.selectById(id);
        if (c == null) throw new BusinessException("活动不存在", 404);
        c.setEnabled(enabled ? 1 : 0);
        campaignMapper.updateById(c);
        return Map.of("ok", true);
    }

    public Map<String, Object> deleteCampaign(Long id) {
        campaignMapper.deleteById(id);
        return Map.of("ok", true);
    }

    // ══ 充值码 ════════════════════════════════════════════════════

    /** 批量生成 */
    @Transactional
    public Map<String, Object> generateCodes(BigDecimal amount, int count, Integer validDays,
                                             Long forAgentId, String note) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("面额必须大于 0");
        }
        if (count <= 0 || count > 1000) {
            throw new BusinessException("生成数量必须在 1 - 1000 之间");
        }
        if (validDays != null && validDays < 0) {
            throw new BusinessException("有效期天数不能为负");
        }
        if (forAgentId != null) {
            Agent target = agentMapper.selectById(forAgentId);
            if (target == null || target.getEnabled() == null || target.getEnabled() != 1
                    || target.getParentId() != null) {
                throw new BusinessException("指定代理不存在、已停用或不是总代理");
            }
        }
        LocalDateTime expireTime = (validDays != null && validDays > 0)
                ? LocalDateTime.now().plusDays(validDays) : null;

        List<String> codes = new ArrayList<>();
        String face = amount.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        for (int i = 0; i < count; i++) {
            String code = null;
            for (int guard = 0; guard < 20; guard++) {
                String candidate = String.format("NEP-%s-%s-%s", face, randBlock(), randBlock());
                if (codeMapper.selectCount(new LambdaQueryWrapper<AgentRechargeCode>()
                        .eq(AgentRechargeCode::getCode, candidate)) == 0) {
                    code = candidate;
                    break;
                }
            }
            if (code == null) {
                throw new BusinessException("生成充值码失败，请重试");
            }

            AgentRechargeCode c = new AgentRechargeCode();
            c.setCode(code);
            c.setAmount(amount);
            c.setStatus("unused");
            c.setExpireTime(expireTime);
            c.setForAgentId(forAgentId);
            c.setRemark(note);
            c.setCreateBy("admin");
            codeMapper.insert(c);
            codes.add(code);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("codes", codes);
        out.put("count", codes.size());
        return out;
    }

    public Map<String, Object> codes(int page, int pageSize, String status, String keyword) {
        LambdaQueryWrapper<AgentRechargeCode> qw = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            qw.eq(AgentRechargeCode::getStatus, status);
        }
        if (keyword != null && !keyword.isBlank()) {
            qw.like(AgentRechargeCode::getCode, keyword.trim());
        }
        qw.orderByDesc(AgentRechargeCode::getId);

        var p = codeMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);
        Map<Long, String> agents = new LinkedHashMap<>();
        for (Agent a : agentMapper.selectList(new LambdaQueryWrapper<Agent>())) {
            agents.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentRechargeCode c : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("amount", c.getAmount());
            m.put("status", c.getStatus());
            m.put("used_by", c.getAgentId());
            m.put("used_by_name", c.getAgentId() == null ? null
                    : agents.getOrDefault(c.getAgentId(), "#" + c.getAgentId()));
            m.put("used_time", c.getUsedTime());
            m.put("expire_time", c.getExpireTime());
            m.put("remark", c.getRemark());
            m.put("create_time", c.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    public Map<String, Object> voidCode(Long id) {
        AgentRechargeCode c = codeMapper.selectById(id);
        if (c == null) throw new BusinessException("充值码不存在", 404);
        if ("used".equals(c.getStatus())) throw new BusinessException("已使用的充值码不能作废");
        c.setStatus("void");
        codeMapper.updateById(c);
        return Map.of("ok", true);
    }

    // ══ 资金 ══════════════════════════════════════════════════════

    /** 平台流水 */
    public Map<String, Object> ledger(int page, int pageSize, Long agentId, String keyword,
                                      String bizType, Integer days) {
        LambdaQueryWrapper<AgentLedger> qw = new LambdaQueryWrapper<>();
        List<Long> directAgentIds = directAgentIds();
        if (directAgentIds.isEmpty()) return Map.of("items", List.of(), "total", 0L);
        if (agentId != null) {
            if (!directAgentIds.contains(agentId)) return Map.of("items", List.of(), "total", 0L);
            qw.eq(AgentLedger::getAgentId, agentId);
        } else {
            qw.in(AgentLedger::getAgentId, directAgentIds);
        }
        if (bizType != null && !bizType.isBlank()) {
            qw.eq(AgentLedger::getBizType, bizType.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            qw.and(w -> w.like(AgentLedger::getRef, kw).or().like(AgentLedger::getRemark, kw));
        }
        if (days != null && days > 0) {
            qw.ge(AgentLedger::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        qw.orderByDesc(AgentLedger::getId);

        var p = ledgerMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);
        Map<Long, String> agents = new LinkedHashMap<>();
        for (Agent a : directAgents()) {
            agents.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentLedger l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("agent_id", l.getAgentId());
            m.put("agent_name", agents.getOrDefault(l.getAgentId(), "#" + l.getAgentId()));
            m.put("amount", l.getAmount());
            m.put("balance_after", l.getBalanceAfter());
            m.put("type", l.getBizType());
            m.put("unit_price", l.getUnitPrice());
            m.put("ref", l.getRef());
            m.put("remark", l.getRemark());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /**
     * 平台流水汇总（总代理范围或指定总代理）。
     *
     * @param agentId 代理 id，null = 全部总代理
     * @param days    统计区间（1/7/30，null = 全部时间）
     */
    public Map<String, Object> ledgerSummary(Long agentId, Integer days) {
        LambdaQueryWrapper<AgentLedger> q = new LambdaQueryWrapper<>();
        List<Long> directAgentIds = directAgentIds();
        if (agentId != null) {
            q.eq(AgentLedger::getAgentId, directAgentIds.contains(agentId) ? agentId : -1L);
        } else if (directAgentIds.isEmpty()) {
            q.eq(AgentLedger::getAgentId, -1L);
        } else {
            q.in(AgentLedger::getAgentId, directAgentIds);
        }
        if (days != null && days > 0) {
            q.ge(AgentLedger::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        List<AgentLedger> all = ledgerMapper.selectList(q);

        BigDecimal charged = BigDecimal.ZERO;   // 充值入账
        BigDecimal spent = BigDecimal.ZERO;     // 制卡扣款（正数展示）
        BigDecimal refunded = BigDecimal.ZERO;  // 作废退回
        BigDecimal adjust = BigDecimal.ZERO;    // 人工调账
        BigDecimal net = BigDecimal.ZERO;       // 区间净变动
        Set<Long> touched = new HashSet<>();

        for (AgentLedger l : all) {
            if (l.getAmount() == null) continue;
            net = net.add(l.getAmount());
            touched.add(l.getAgentId());
            String t = l.getBizType() == null ? "" : l.getBizType();
            switch (t) {
                case "recharge" -> charged = charged.add(l.getAmount());
                case "generate" -> spent = spent.add(l.getAmount().abs());
                case "refund" -> refunded = refunded.add(l.getAmount());
                case "adjust" -> adjust = adjust.add(l.getAmount());
                default -> { }
            }
        }

        BigDecimal totalBalance = BigDecimal.ZERO;
        for (Agent a : directAgents()) {
            if (a.getBalance() != null) totalBalance = totalBalance.add(a.getBalance());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("charged", charged);
        out.put("spent", spent);
        out.put("refunded", refunded);
        out.put("adjust", adjust);
        out.put("net", net);
        out.put("count", all.size());
        out.put("agent_count", touched.size());
        out.put("balance", totalBalance);
        return out;
    }

    /**
     * 按代理对账总览：每个代理一行的发放 / 消耗 / 退回 / 净增 / 剩余额度。
     *
     * @param days 统计区间（null = 全部时间），余额与最后变动时间不受区间限制
     */
    public Map<String, Object> agentLedgerSummary(Integer days) {
        List<Long> directAgentIds = directAgentIds();
        LambdaQueryWrapper<AgentLedger> q = new LambdaQueryWrapper<>();
        if (directAgentIds.isEmpty()) q.eq(AgentLedger::getAgentId, -1L);
        else q.in(AgentLedger::getAgentId, directAgentIds);
        if (days != null && days > 0) {
            q.ge(AgentLedger::getCreateTime, LocalDateTime.now().minusDays(days));
        }
        q.orderByAsc(AgentLedger::getCreateTime);
        List<AgentLedger> all = ledgerMapper.selectList(q);

        List<Agent> agents = directAgents();

        Map<Long, Map<String, Object>> buckets = new LinkedHashMap<>();
        for (Agent a : agents) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("agent_id", a.getId());
            b.put("username", a.getUsername());
            b.put("charged", BigDecimal.ZERO);
            b.put("spent", BigDecimal.ZERO);
            b.put("refunded", BigDecimal.ZERO);
            b.put("adjust", BigDecimal.ZERO);
            b.put("net", BigDecimal.ZERO);
            b.put("count", 0);
            b.put("balance", a.getBalance() == null ? BigDecimal.ZERO : a.getBalance());
            b.put("last_time", null);
            buckets.put(a.getId(), b);
        }

        for (AgentLedger l : all) {
            Map<String, Object> b = buckets.get(l.getAgentId());
            if (b == null || l.getAmount() == null) continue;
            BigDecimal amt = l.getAmount();
            b.put("net", ((BigDecimal) b.get("net")).add(amt));
            b.put("count", ((Integer) b.get("count")) + 1);
            String t = l.getBizType() == null ? "" : l.getBizType();
            switch (t) {
                case "recharge" -> b.put("charged", ((BigDecimal) b.get("charged")).add(amt));
                case "generate" -> b.put("spent", ((BigDecimal) b.get("spent")).add(amt.abs()));
                case "refund" -> b.put("refunded", ((BigDecimal) b.get("refunded")).add(amt));
                case "adjust" -> b.put("adjust", ((BigDecimal) b.get("adjust")).add(amt));
                default -> { }
            }
            if (l.getCreateTime() != null) b.put("last_time", l.getCreateTime());
        }

        BigDecimal tCharged = BigDecimal.ZERO;
        BigDecimal tSpent = BigDecimal.ZERO;
        BigDecimal tRefunded = BigDecimal.ZERO;
        BigDecimal tAdjust = BigDecimal.ZERO;
        BigDecimal tNet = BigDecimal.ZERO;
        BigDecimal tBalance = BigDecimal.ZERO;
        int tCount = 0;
        for (Map<String, Object> r : buckets.values()) {
            tCharged = tCharged.add((BigDecimal) r.get("charged"));
            tSpent = tSpent.add((BigDecimal) r.get("spent"));
            tRefunded = tRefunded.add((BigDecimal) r.get("refunded"));
            tAdjust = tAdjust.add((BigDecimal) r.get("adjust"));
            tNet = tNet.add((BigDecimal) r.get("net"));
            tBalance = tBalance.add((BigDecimal) r.get("balance"));
            tCount += (Integer) r.get("count");
        }

        Map<String, Object> total = new LinkedHashMap<>();
        total.put("charged", tCharged);
        total.put("spent", tSpent);
        total.put("refunded", tRefunded);
        total.put("adjust", tAdjust);
        total.put("net", tNet);
        total.put("balance", tBalance);
        total.put("count", tCount);
        total.put("agent_count", buckets.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", new ArrayList<>(buckets.values()));
        out.put("total", total);
        return out;
    }

    /**
     * 月度对账单：近 N 个月的入账 / 扣款 / 退回 / 净变动 / 月末结余。
     *
     * @param months 月份数（默认 6，上限 24）
     */
    public Map<String, Object> ledgerMonthly(Integer months) {
        int n = (months == null || months <= 0) ? 6 : Math.min(months, 24);
        LocalDateTime firstOfThisMonth = LocalDateTime.now().withDayOfMonth(1)
                .toLocalDate().atStartOfDay();
        LocalDateTime from = firstOfThisMonth.minusMonths(n - 1L);

        List<Long> directAgentIds = directAgentIds();
        LambdaQueryWrapper<AgentLedger> monthlyQuery = new LambdaQueryWrapper<>();
        if (directAgentIds.isEmpty()) monthlyQuery.eq(AgentLedger::getAgentId, -1L);
        else monthlyQuery.in(AgentLedger::getAgentId, directAgentIds);
        List<AgentLedger> all = ledgerMapper.selectList(monthlyQuery
                .ge(AgentLedger::getCreateTime, from)
                .orderByAsc(AgentLedger::getCreateTime));

        // 月度桶（按时间正序插入）
        Map<String, Map<String, Object>> buckets = new LinkedHashMap<>();
        Map<String, Map<Long, BigDecimal>> lastBalance = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            String key = from.plusMonths(i).toLocalDate().toString().substring(0, 7);
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("month", key);
            b.put("recharge", BigDecimal.ZERO);
            b.put("adjust", BigDecimal.ZERO);
            b.put("generate", BigDecimal.ZERO);
            b.put("refund", BigDecimal.ZERO);
            b.put("net", BigDecimal.ZERO);
            b.put("closing", BigDecimal.ZERO);
            b.put("count", 0);
            buckets.put(key, b);
            lastBalance.put(key, new LinkedHashMap<>());
        }

        for (AgentLedger l : all) {
            if (l.getCreateTime() == null || l.getAmount() == null) continue;
            String key = l.getCreateTime().toLocalDate().toString().substring(0, 7);
            Map<String, Object> b = buckets.get(key);
            if (b == null) continue;
            BigDecimal amt = l.getAmount();
            b.put("net", ((BigDecimal) b.get("net")).add(amt));
            b.put("count", ((Integer) b.get("count")) + 1);
            String t = l.getBizType() == null ? "" : l.getBizType();
            switch (t) {
                case "recharge" -> b.put("recharge", ((BigDecimal) b.get("recharge")).add(amt));
                case "adjust" -> b.put("adjust", ((BigDecimal) b.get("adjust")).add(amt));
                case "generate" -> b.put("generate", ((BigDecimal) b.get("generate")).add(amt));
                case "refund" -> b.put("refund", ((BigDecimal) b.get("refund")).add(amt));
                default -> { }
            }
            lastBalance.get(key).put(l.getAgentId(), l.getBalanceAfter());
        }

        // 月末结余 = 各代理该月最后一条 balance_after 之和
        for (String key : buckets.keySet()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (BigDecimal v : lastBalance.get(key).values()) {
                if (v != null) sum = sum.add(v);
            }
            buckets.get(key).put("closing", sum);
        }

        // 倒序：最近月在前
        List<Map<String, Object>> rows = new ArrayList<>(buckets.values());
        Collections.reverse(rows);

        BigDecimal rechargeTotal = BigDecimal.ZERO;
        BigDecimal generateTotal = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            rechargeTotal = rechargeTotal.add((BigDecimal) r.get("recharge"));
            generateTotal = generateTotal.add((BigDecimal) r.get("generate"));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("months", n);
        out.put("recharge_total", rechargeTotal);
        out.put("generate_total", generateTotal);
        return out;
    }

    /** 代理结算（按月） */
    public Map<String, Object> settlement(String period) {
        LocalDateTime start = LocalDateTime.now().withDayOfMonth(1).toLocalDate().atStartOfDay();
        LocalDateTime end = start.plusMonths(1);
        if (period != null && !period.isBlank()) {
            try {
                LocalDateTime t = LocalDateTime.parse(period + "-01T00:00:00");
                start = t;
                end = t.plusMonths(1);
            } catch (Exception ignored) {
            }
        }

        List<Agent> agents = directAgents();
        List<Map<String, Object>> rows = new ArrayList<>();

        for (Agent a : agents) {
            List<AgentLedger> logs = ledgerMapper.selectList(new LambdaQueryWrapper<AgentLedger>()
                    .eq(AgentLedger::getAgentId, a.getId())
                    .ge(AgentLedger::getCreateTime, start)
                    .lt(AgentLedger::getCreateTime, end)
                    .orderByAsc(AgentLedger::getId));

            BigDecimal recharge = BigDecimal.ZERO;
            BigDecimal consume = BigDecimal.ZERO;
            // 期初 = 本月第一笔流水发生前的余额（月初余额）
            BigDecimal opening = null;

            for (AgentLedger l : logs) {
                if (l.getAmount() == null) continue;
                if (l.getAmount().compareTo(BigDecimal.ZERO) > 0) {
                    recharge = recharge.add(l.getAmount());
                } else {
                    consume = consume.add(l.getAmount().abs());
                }
                if (opening == null && l.getBalanceAfter() != null) {
                    opening = l.getBalanceAfter().subtract(l.getAmount());
                }
            }
            if (opening == null) {
                // 本月没有流水：月初余额取本月之前最后一条流水的 balance_after，没有则用当前余额
                AgentLedger before = ledgerMapper.selectOne(new LambdaQueryWrapper<AgentLedger>()
                        .eq(AgentLedger::getAgentId, a.getId())
                        .lt(AgentLedger::getCreateTime, start)
                        .orderByDesc(AgentLedger::getId).last("LIMIT 1"));
                opening = before != null && before.getBalanceAfter() != null
                        ? before.getBalanceAfter()
                        : (a.getBalance() == null ? BigDecimal.ZERO : a.getBalance());
            }

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("username", a.getUsername());
            m.put("opening", opening);
            m.put("recharge", recharge);
            m.put("consume", consume);
            m.put("closing", opening.add(recharge).subtract(consume));
            rows.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("period", start.toLocalDate().toString().substring(0, 7));
        out.put("items", rows);
        return out;
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    /** 总代理 = 没有上级（parent_id IS NULL），与代理列表 / 代理总览口径一致 */
    private List<Agent> directAgents() {
        return agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .isNull(Agent::getParentId)
                .orderByDesc(Agent::getBalance));
    }

    private List<Long> directAgentIds() {
        List<Long> ids = new ArrayList<>();
        for (Agent agent : directAgents()) {
            ids.add(agent.getId());
        }
        return ids;
    }

    private String randBlock() {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder(4);
        for (int i = 0; i < 4; i++) sb.append(chars.charAt(rnd.nextInt(chars.length())));
        return sb.toString();
    }

    private static LocalDateTime parseTime(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDateTime.parse(s.length() == 10 ? s + "T00:00:00" : s);
        } catch (Exception e) {
            return null;
        }
    }
}
