package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 卡密类型管理（代理商可自建有效期天数）。
 */
@Service
public class CardTypeService {

    private final AgentCardTypeMapper mapper;
    private final AgentCardMapper cardMapper;
    private final AgentMapper agentMapper;

    public CardTypeService(AgentCardTypeMapper mapper, AgentCardMapper cardMapper, AgentMapper agentMapper) {
        this.mapper = mapper;
        this.cardMapper = cardMapper;
        this.agentMapper = agentMapper;
    }

    /** 当前代理实际提卡单价：总代理 = 单价 × 折扣，下级 = 自己单价（与 CardService.billingUnitPrice 一致）。 */
    private java.math.BigDecimal effectiveUnitPrice(Long agentId) {
        if (agentId == null || agentId <= 1L) return null;
        Agent a = agentMapper.selectById(agentId);
        if (a == null || a.getUnitPrice() == null) return null;
        return CardService.billingUnitPrice(a);
    }

    /**
     * 可见类型。
     * <ul>
     *   <li>agentId = null：管理端视角，返回全部代理自建的卡型</li>
     *   <li>agentId 非 null 且 ownVisible=true：只返回该代理自己建的卡型</li>
     *   <li>agentId 非 null 且 ownVisible=false：该代理没有卡密类型权限，回退为平台卡型（agent_id=0，只读）</li>
     * </ul>
     */
    public Map<String, Object> list(Long agentId) {
        return list(agentId, true);
    }

    public Map<String, Object> list(Long agentId, boolean ownVisible) {
        boolean fallback = agentId != null && !ownVisible;
        LambdaQueryWrapper<AgentCardType> tq = new LambdaQueryWrapper<>();
        if (fallback) {
            tq.and(w -> w.eq(AgentCardType::getAgentId, 0L).or().isNull(AgentCardType::getAgentId));
        } else if (agentId != null) {
            tq.eq(AgentCardType::getAgentId, agentId);
        }
        tq.orderByAsc(AgentCardType::getSortOrder)
          .orderByAsc(AgentCardType::getId);
        List<AgentCardType> all = mapper.selectList(tq);

        // 统计每个卡种下的可用库存（unused 状态的卡密数）
        LambdaQueryWrapper<AgentCard> cq = new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getStatus, "unused");
        if (agentId != null && !fallback) {
            cq.eq(AgentCard::getAgentId, agentId);
        }
        List<AgentCard> cards = cardMapper.selectList(cq);
        Map<Long, Long> stockMap = new LinkedHashMap<>();
        for (AgentCard c : cards) {
            stockMap.merge(c.getCardTypeId(), 1L, Long::sum);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        java.math.BigDecimal effective = effectiveUnitPrice(agentId);
        for (AgentCardType t : all) {
            Map<String, Object> m = toMap(t, effective);
            m.put("stock", stockMap.getOrDefault(t.getId(), 0L));
            // 平台卡型对代理只读：不能改、不能启停
            m.put("readonly", fallback);
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("platform_fallback", fallback);
        return out;
    }

    /** 新增类型（代理商自建） */
    public Map<String, Object> create(Long agentId, String name, String prefix,
                                      Integer durationDays, Integer durationHours,
                                      java.math.BigDecimal pointsPerDay,
                                      java.math.BigDecimal unitPrice, String remark,
                                      boolean enabled, boolean oncePerMachine) {
        if (name == null || name.isBlank()) {
            throw new BusinessException("类型名称不能为空");
        }
        if (prefix == null || prefix.isBlank()) {
            throw new BusinessException("前缀不能为空");
        }
        if (durationDays == null || durationDays < 0) {
            throw new BusinessException("有效期天数不能为负（0 表示不按天计）");
        }
        if (durationHours != null && durationHours < 0) {
            throw new BusinessException("有效期小时数不能为负");
        }
        long totalHours = durationDays * 24L + (durationHours == null ? 0 : durationHours);
        if (totalHours <= 0) {
            throw new BusinessException("有效期必须大于 0");
        }
        if (pointsPerDay != null && pointsPerDay.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException("每小时点数必须大于 0");
        }
        if (unitPrice != null && unitPrice.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException("单价必须大于 0");
        }
        String cleanPrefix = prefix.trim().toUpperCase();
        if (!cleanPrefix.matches("[A-Z0-9]{1,8}")) {
            throw new BusinessException("前缀只能是 1-8 位字母或数字");
        }
        // 同前缀不允许重复（全局唯一，卡密码靠前缀区分来源）
        Long exists = mapper.selectCount(new LambdaQueryWrapper<AgentCardType>()
                .eq(AgentCardType::getPrefix, cleanPrefix));
        if (exists != null && exists > 0) {
            throw new BusinessException("前缀「" + cleanPrefix + "」已被占用");
        }

        AgentCardType t = new AgentCardType();
        t.setAgentId(agentId);
        t.setName(name.trim());
        t.setPrefix(cleanPrefix);
        t.setDurationDays(durationDays);
        t.setDurationHours(durationHours == null ? 0 : durationHours);
        t.setPointsPerDay(pointsPerDay == null ? java.math.BigDecimal.ONE : pointsPerDay);
        t.setUnitPrice(unitPrice == null ? new java.math.BigDecimal("1.40") : unitPrice);
        t.setOriginalPrice(new java.math.BigDecimal("2.00"));
        t.setEnabled(enabled ? 1 : 0);
        t.setOncePerMachine(oncePerMachine ? 1 : 0);
        t.setSortOrder(100);
        t.setRemark(remark);
        t.setCreateBy("agent");
        mapper.insert(t);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", t.getId());
        out.put("item", toMap(t, effectiveUnitPrice(agentId)));
        return out;
    }

    /** 启用 / 停用（只能操作自己创建的类型） */
    public Map<String, Object> toggle(Long agentId, Long id, boolean enabled) {
        AgentCardType t = mapper.selectById(id);
        if (t == null) {
            throw new BusinessException("类型不存在", 404);
        }
        if (t.getAgentId() == null || !t.getAgentId().equals(agentId)) {
            throw new BusinessException("只能操作自己创建的类型", 403);
        }
        t.setEnabled(enabled ? 1 : 0);
        t.setUpdateBy("agent:" + agentId);
        mapper.updateById(t);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("enabled", t.getEnabled());
        return out;
    }

    /** 修改类型（只能改自己创建的；平台公共类型不可改） */
    public Map<String, Object> update(Long agentId, Long id, String name, String prefix,
                                      Integer durationDays, Integer durationHours,
                                      java.math.BigDecimal pointsPerDay,
                                      java.math.BigDecimal unitPrice, String remark,
                                      Boolean enabled, Boolean oncePerMachine) {
        AgentCardType t = mapper.selectById(id);
        if (t == null) {
            throw new BusinessException("类型不存在", 404);
        }
        if (t.getAgentId() == null || !t.getAgentId().equals(agentId)) {
            throw new BusinessException("只能修改自己创建的类型", 403);
        }
        if (name == null || name.isBlank()) {
            throw new BusinessException("类型名称不能为空");
        }
        if (durationDays != null && durationDays < 0) {
            throw new BusinessException("有效期天数不能为负（0 表示不按天计）");
        }
        if (durationHours != null && durationHours < 0) {
            throw new BusinessException("有效期小时数不能为负");
        }
        int nextDays = durationDays != null ? durationDays : (t.getDurationDays() == null ? 0 : t.getDurationDays());
        int nextHours = durationHours != null ? durationHours : (t.getDurationHours() == null ? 0 : t.getDurationHours());
        if (nextDays * 24L + nextHours <= 0) {
            throw new BusinessException("有效期必须大于 0");
        }
        java.math.BigDecimal nextPoints = pointsPerDay != null ? pointsPerDay : t.getPointsPerDay();
        if (nextPoints != null && nextPoints.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException("每小时点数必须大于 0");
        }
        java.math.BigDecimal nextPrice = unitPrice != null ? unitPrice : t.getUnitPrice();
        if (nextPrice != null && nextPrice.compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException("单价必须大于 0");
        }
        // 前缀变更时校验唯一性（排除自己）
        if (prefix != null && !prefix.isBlank()) {
            String cleanPrefix = prefix.trim().toUpperCase();
            if (!cleanPrefix.matches("[A-Z0-9]{1,8}")) {
                throw new BusinessException("前缀只能是 1-8 位字母或数字");
            }
            Long exists = mapper.selectCount(new LambdaQueryWrapper<AgentCardType>()
                    .eq(AgentCardType::getPrefix, cleanPrefix)
                    .ne(AgentCardType::getId, id));
            if (exists != null && exists > 0) {
                throw new BusinessException("前缀「" + cleanPrefix + "」已被占用");
            }
            t.setPrefix(cleanPrefix);
        }

        t.setName(name.trim());
        if (durationDays != null) {
            t.setDurationDays(durationDays);
        }
        if (durationHours != null) {
            t.setDurationHours(durationHours);
        }
        if (pointsPerDay != null) {
            t.setPointsPerDay(pointsPerDay);
        }
        if (unitPrice != null) {
            t.setUnitPrice(unitPrice);
        }
        if (remark != null) {
            t.setRemark(remark);
        }
        if (enabled != null) {
            t.setEnabled(enabled ? 1 : 0);
        }
        if (oncePerMachine != null) {
            t.setOncePerMachine(oncePerMachine ? 1 : 0);
        }
        t.setUpdateBy("agent:" + agentId);
        mapper.updateById(t);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", t.getId());
        out.put("item", toMap(t, effectiveUnitPrice(agentId)));
        return out;
    }

    private Map<String, Object> toMap(AgentCardType t, java.math.BigDecimal effectiveUnitPrice) {
        Map<String, Object> m = new LinkedHashMap<>();
        int days = t.getDurationDays() == null ? 0 : t.getDurationDays();
        int extraHours = t.getDurationHours() == null ? 0 : t.getDurationHours();
        java.math.BigDecimal totalHours = java.math.BigDecimal.valueOf(days * 24L + extraHours);
        java.math.BigDecimal unitPrice = effectiveUnitPrice != null ? effectiveUnitPrice : t.getUnitPrice();
        m.put("id", t.getId());
        m.put("agent_id", t.getAgentId());
        m.put("name", t.getName());
        m.put("prefix", t.getPrefix());
        m.put("duration_days", days);
        m.put("duration_hours", extraHours);
        m.put("total_hours", totalHours);
        m.put("points_per_day", t.getPointsPerDay());
        // 点数额度按小时计价：每小时点数 × 总小时数
        m.put("points_cost", t.getPointsPerDay().multiply(totalHours)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("points_per_hour", t.getPointsPerDay());
        m.put("unit_price", unitPrice);
        m.put("original_price", t.getOriginalPrice());
        // 整卡价按小时计价：总小时数 × 当前实际提卡单价
        m.put("price", unitPrice.multiply(totalHours)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("original_total", t.getOriginalPrice().multiply(totalHours)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("enabled", t.getEnabled());
        m.put("once_per_machine", t.getOncePerMachine() == null ? 0 : t.getOncePerMachine());
        m.put("sort_order", t.getSortOrder());
        m.put("remark", t.getRemark());
        m.put("created_at", t.getCreateTime());
        return m;
    }
}
