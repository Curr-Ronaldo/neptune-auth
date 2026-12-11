package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentLine;
import com.neptune.auth.domain.entity.AgentTier;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.mapper.AgentLineMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentTierMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * 价格线解析：作者端（admin，id=1）之下的每个总代理都是一条独立的线。
 *
 * - 线上有自己的「平台基准单价」和「等级档次」
 * - 其下级代理全部继承这条线的价格与折扣
 * - 线基准价不得低于平台基准价（最多相等）
 * - 作者端自己的价格就是平台默认（rootAgentId = 0）
 */
@Service
public class PricingScopeService {

    /** 平台默认线（作者端/全局） */
    public static final long PLATFORM_LINE = 0L;

    private final AgentMapper agentMapper;
    private final AgentLineMapper lineMapper;
    private final AgentTierMapper tierMapper;
    private final PlatformPricingLogMapper pricingLogMapper;

    public PricingScopeService(AgentMapper agentMapper, AgentLineMapper lineMapper,
                               AgentTierMapper tierMapper, PlatformPricingLogMapper pricingLogMapper) {
        this.agentMapper = agentMapper;
        this.lineMapper = lineMapper;
        this.tierMapper = tierMapper;
        this.pricingLogMapper = pricingLogMapper;
    }

    /** 平台最新基准单价（每小时） */
    public BigDecimal platformBasePrice() {
        PlatformPricingLog last = pricingLogMapper.selectOne(
                new LambdaQueryWrapper<PlatformPricingLog>()
                        .orderByDesc(PlatformPricingLog::getId).last("LIMIT 1"));
        return last == null || last.getNewPrice() == null
                ? BigDecimal.ZERO : last.getNewPrice();
    }

    /**
     * 找到该代理所属线的根（总代理）id。
     * 直接挂在作者端下的代理（parent_id 为空/1）→ 自己就是一条线的根；
     * 作者端自己 → 返回 PLATFORM_LINE。
     */
    public long lineOf(Long agentId) {
        if (agentId == null || agentId <= 1) return PLATFORM_LINE;
        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) return PLATFORM_LINE;
        Agent current = agent;
        // 往上走到 parent 为空（或作者端）之前最后一个节点
        for (int guard = 0; guard < 32 && current.getParentId() != null
                && current.getParentId() > 1; guard++) {
            Agent parent = agentMapper.selectById(current.getParentId());
            if (parent == null) break;
            current = parent;
        }
        return current.getId() == null ? PLATFORM_LINE : current.getId();
    }

    /** 该代理这条线的基准单价：线上有配置就用线的，否则用平台价 */
    public BigDecimal basePriceFor(Long agentId) {
        long line = lineOf(agentId);
        if (line == PLATFORM_LINE) return platformBasePrice();
        AgentLine row = lineMapper.selectById(line);
        return row == null || row.getBaseUnitPrice() == null
                ? platformBasePrice() : row.getBaseUnitPrice();
    }

    /** 该代理这条线的等级档次：线上有就用线的，否则用平台默认档 */
    public AgentTier tierFor(Long agentId, Integer level) {
        if (level == null) return null;
        long line = lineOf(agentId);
        if (line != PLATFORM_LINE) {
            AgentTier own = tierMapper.selectOne(new LambdaQueryWrapper<AgentTier>()
                    .eq(AgentTier::getRootAgentId, line)
                    .eq(AgentTier::getLevel, level));
            if (own != null) return own;
        }
        return tierMapper.selectOne(new LambdaQueryWrapper<AgentTier>()
                .eq(AgentTier::getRootAgentId, PLATFORM_LINE)
                .eq(AgentTier::getLevel, level));
    }

    /** 设置/更新某条线的基准单价；低于平台价直接拒绝 */
    public AgentLine saveLinePrice(Long rootAgentId, BigDecimal price, String operator) {
        if (rootAgentId == null || rootAgentId <= 1) {
            throw new com.neptune.auth.common.BusinessException("请选择一个总代理");
        }
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) {
            throw new com.neptune.auth.common.BusinessException("基准单价必须大于 0");
        }
        BigDecimal platform = platformBasePrice();
        if (platform.compareTo(BigDecimal.ZERO) > 0 && price.compareTo(platform) < 0) {
            throw new com.neptune.auth.common.BusinessException(
                    "线上基准单价不能低于平台基准价 ¥" + platform.setScale(4, java.math.RoundingMode.HALF_UP));
        }
        AgentLine row = lineMapper.selectById(rootAgentId);
        if (row == null) {
            row = new AgentLine();
            row.setRootAgentId(rootAgentId);
            row.setBaseUnitPrice(price);
            row.setUpdateBy(operator);
            lineMapper.insert(row);
        } else {
            row.setBaseUnitPrice(price);
            row.setUpdateBy(operator);
            lineMapper.updateById(row);
        }
        return row;
    }
}