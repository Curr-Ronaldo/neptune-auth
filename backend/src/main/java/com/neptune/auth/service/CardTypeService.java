package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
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

    public CardTypeService(AgentCardTypeMapper mapper, AgentCardMapper cardMapper) {
        this.mapper = mapper;
        this.cardMapper = cardMapper;
    }

    /**
     * 可见类型。
     * <ul>
     *   <li>agentId = null：管理端视角，返回全部代理自建的卡型</li>
     *   <li>agentId 非 null：只返回该代理自己建的卡型</li>
     * </ul>
     * 平台不再预置固定卡型，卡型全部由各代理自行创建。
     */
    public Map<String, Object> list(Long agentId) {
        LambdaQueryWrapper<AgentCardType> tq = new LambdaQueryWrapper<AgentCardType>()
                .eq(AgentCardType::getEnabled, 1);
        if (agentId != null) {
            tq.eq(AgentCardType::getAgentId, agentId);
        }
        tq.orderByAsc(AgentCardType::getSortOrder)
          .orderByAsc(AgentCardType::getId);
        List<AgentCardType> all = mapper.selectList(tq);

        // 统计每个卡种下的可用库存（unused 状态的卡密数）
        LambdaQueryWrapper<AgentCard> cq = new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getStatus, "unused");
        if (agentId != null) {
            cq.eq(AgentCard::getAgentId, agentId);
        }
        List<AgentCard> cards = cardMapper.selectList(cq);
        Map<Long, Long> stockMap = new LinkedHashMap<>();
        for (AgentCard c : cards) {
            stockMap.merge(c.getCardTypeId(), 1L, Long::sum);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCardType t : all) {
            Map<String, Object> m = toMap(t);
            m.put("stock", stockMap.getOrDefault(t.getId(), 0L));
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        return out;
    }

    /** 新增类型（代理商自建） */
    public Map<String, Object> create(Long agentId, String name, String prefix,
                                      Integer durationDays, java.math.BigDecimal pointsPerDay,
                                      java.math.BigDecimal unitPrice, String remark,
                                      boolean enabled) {
        if (name == null || name.isBlank()) {
            throw new BusinessException("类型名称不能为空");
        }
        if (prefix == null || prefix.isBlank()) {
            throw new BusinessException("前缀不能为空");
        }
        if (durationDays == null || durationDays < 0) {
            throw new BusinessException("有效期天数不能为负（0 表示永久有效）");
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
        t.setPointsPerDay(pointsPerDay == null ? java.math.BigDecimal.ONE : pointsPerDay);
        t.setUnitPrice(unitPrice == null ? new java.math.BigDecimal("1.40") : unitPrice);
        t.setOriginalPrice(new java.math.BigDecimal("2.00"));
        t.setEnabled(enabled ? 1 : 0);
        t.setSortOrder(100);
        t.setRemark(remark);
        t.setCreateBy("agent");
        mapper.insert(t);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", t.getId());
        out.put("item", toMap(t));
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
                                      Integer durationDays, java.math.BigDecimal pointsPerDay,
                                      java.math.BigDecimal unitPrice, String remark,
                                      Boolean enabled) {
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
            throw new BusinessException("有效期天数不能为负（0 表示永久有效）");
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
        t.setUpdateBy("agent:" + agentId);
        mapper.updateById(t);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("id", t.getId());
        out.put("item", toMap(t));
        return out;
    }

    private Map<String, Object> toMap(AgentCardType t) {
        Map<String, Object> m = new LinkedHashMap<>();
        java.math.BigDecimal days = java.math.BigDecimal.valueOf(t.getDurationDays());
        m.put("id", t.getId());
        m.put("agent_id", t.getAgentId());
        m.put("name", t.getName());
        m.put("prefix", t.getPrefix());
        m.put("duration_days", t.getDurationDays());
        m.put("points_per_day", t.getPointsPerDay());
        // 点数额度按小时计价：1 点/小时 → 30 天 = 1 × 24 × 30 = 720 点
        m.put("points_cost", t.getPointsPerDay()
                .multiply(java.math.BigDecimal.valueOf(24))
                .multiply(days)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("points_per_hour", t.getPointsPerDay());
        m.put("unit_price", t.getUnitPrice());
        m.put("original_price", t.getOriginalPrice());
        // 整卡价按小时计价：天数 × 24 小时 × 每小时单价
        java.math.BigDecimal hours = days.multiply(java.math.BigDecimal.valueOf(24));
        m.put("price", t.getUnitPrice().multiply(hours)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("original_total", t.getOriginalPrice().multiply(hours)
                .setScale(2, java.math.RoundingMode.HALF_UP));
        m.put("enabled", t.getEnabled());
        m.put("sort_order", t.getSortOrder());
        m.put("remark", t.getRemark());
        m.put("created_at", t.getCreateTime());
        return m;
    }
}
