package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentTier;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentTierMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import com.neptune.auth.domain.entity.SystemSetting;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 代理等级档位管理与自动升档。
 *
 * 规则：
 *   1. 档位按 level 升序，discount 递减（等级越高越便宜）。
 *   2. 代理累计充值（agent.total_recharge）达到某档 threshold 时，自动升到该档。
 *   3. 累计充值只增不减，已达成的档位不会掉级。
 *   4. 手动改档后 manualTier=1，不再参与自动升档，直到手动改回。
 */
@Service
public class AgentTierService {

    private final AgentTierMapper tierMapper;
    private final AgentMapper agentMapper;
    private final SystemSettingMapper settingMapper;

    public AgentTierService(AgentTierMapper tierMapper, AgentMapper agentMapper,
                            SystemSettingMapper settingMapper) {
        this.tierMapper = tierMapper;
        this.agentMapper = agentMapper;
        this.settingMapper = settingMapper;
    }

    /** 读配置开关：默认 true（未配置时视为开启） */
    private boolean flag(String key) {
        SystemSetting s = settingMapper.selectOne(
                new QueryWrapper<SystemSetting>().eq("k", key));
        if (s == null || s.getKeyValue() == null) {
            return true;
        }
        String v = s.getKeyValue().trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    /** 全部档位，按等级升序 */
    public List<Map<String, Object>> list() {
        return list(0L);
    }

    /** 按线列出等级：rootAgentId=0 是平台默认档，>0 是某个总代理自己的档 */
    public List<Map<String, Object>> list(Long rootAgentId) {
        final long line = rootAgentId == null ? 0L : rootAgentId;
        List<AgentTier> rows = tierMapper.selectList(
                new LambdaQueryWrapper<AgentTier>()
                        .eq(AgentTier::getRootAgentId, line)
                        .orderByAsc(AgentTier::getLevel));

        // 统计每档有多少代理（按折扣值匹配）
        List<Agent> agents = agentMapper.selectList(null);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (AgentTier t : rows) {
            Map<String, Object> m = toMap(t);
            long count = agents.stream()
                    .filter(a -> a.getDiscount() != null
                            && a.getDiscount().compareTo(t.getDiscount()) == 0)
                    .count();
            m.put("agent_count", count);
            out.add(m);
        }
        return out;
    }

    /** 全量保存（按 level upsert） */
    @Transactional
    public List<Map<String, Object>> saveAll(List<Map<String, Object>> items) {
        return saveAll(items, 0L);
    }

    /** 按线保存等级：rootAgentId=0 写平台默认档，>0 写该总代理自己的档 */
    @Transactional
    public List<Map<String, Object>> saveAll(List<Map<String, Object>> items, Long rootAgentId) {
        final long line = rootAgentId == null ? 0L : rootAgentId;
        if (items == null || items.isEmpty()) {
            return list(line);
        }
        for (Map<String, Object> it : items) {
            Integer level = toInt(it.get("level"));
            if (level == null || level < 1) {
                continue;
            }
            AgentTier existing = tierMapper.selectOne(
                    new QueryWrapper<AgentTier>()
                            .eq("root_agent_id", line)
                            .eq("level", level));

            AgentTier t = existing != null ? existing : new AgentTier();
            t.setRootAgentId(line);
            t.setLevel(level);
            t.setName(str(it.get("name")));
            t.setCode(str(it.get("code")));
            t.setDiscount(dec(it.get("discount")));
            t.setMaxBatch(toInt(it.get("max_batch")));
            t.setCanCreateType(toInt(it.get("can_create_type")));
            t.setThreshold(dec(it.get("threshold")));

            if (t.getName() == null || t.getName().isBlank()
                    || t.getDiscount() == null
                    || t.getMaxBatch() == null
                    || t.getCanCreateType() == null
                    || t.getThreshold() == null) {
                continue;
            }
            if (existing != null) {
                tierMapper.updateById(t);
            } else {
                tierMapper.insert(t);
            }
        }
        return list(line);
    }

    /** 删除档位（按 id 或 level） */
    @Transactional
    public void delete(Long id, Integer level) {
        if (id != null) {
            tierMapper.deleteById(id);
        } else if (level != null) {
            tierMapper.delete(new QueryWrapper<AgentTier>().eq("level", level));
        }
    }

    /**
     * 按累计充值额算出应有的档位。
     * 返回 null 表示没有匹配的档位。
     */
    public AgentTier resolveTier(BigDecimal totalRecharge) {
        if (totalRecharge == null) {
            return null;
        }
        List<AgentTier> rows = tierMapper.selectList(
                new QueryWrapper<AgentTier>().orderByAsc("level"));
        AgentTier best = null;
        for (AgentTier t : rows) {
            if (t.getThreshold() == null || t.getDiscount() == null) {
                continue;
            }
            if (totalRecharge.compareTo(t.getThreshold()) >= 0
                    && (best == null || t.getDiscount().compareTo(best.getDiscount()) < 0)) {
                // 档位高低以折扣为准：折扣越低等级越高（L1 最高），不能按 level 数字大小判断
                best = t;
            }
        }
        return best;
    }

    /**
     * 检查并执行自动升档。
     *
     * @return 升档结果摘要；未升档返回 null
     */
    @Transactional
    public Map<String, Object> promoteIfEligible(Agent agent) {
        if (agent == null || agent.getTotalRecharge() == null) {
            return null;
        }
        // 自动升档总开关关闭时不处理
        if (!flag("agent_auto_promote")) {
            return null;
        }
        // 手动指定的档位不参与自动升档
        if (agent.getManualTier() != null && agent.getManualTier() == 1) {
            return null;
        }

        AgentTier target = resolveTier(agent.getTotalRecharge());
        if (target == null) {
            return null;
        }
        // 只在目标档更便宜（折扣更小）时才升档，避免降级
        if (agent.getDiscount() != null
                && target.getDiscount().compareTo(agent.getDiscount()) >= 0) {
            return null;
        }

        BigDecimal oldDiscount = agent.getDiscount();

        // 升档只改折扣。批量上限与卡型权限由代理自行维护，不再随档位联动。
        Agent patch = new Agent();
        patch.setId(agent.getId());
        patch.setDiscount(target.getDiscount());
        agentMapper.updateById(patch);
        agent.setDiscount(target.getDiscount());

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("promoted", true);
        r.put("agent_id", agent.getId());
        r.put("username", agent.getUsername());
        r.put("total_recharge", agent.getTotalRecharge());
        r.put("from_discount", oldDiscount);
        r.put("to_discount", target.getDiscount());
        r.put("tier_name", target.getName());
        r.put("tier_level", target.getLevel());
        return r;
    }

    /** 累加充值额并触发升档（供余额调整调用） */
    @Transactional
    public Map<String, Object> addRecharge(Agent agent, BigDecimal amount) {
        if (agent == null || amount == null || amount.signum() <= 0) {
            return null;
        }
        BigDecimal cur = agent.getTotalRecharge() == null ? BigDecimal.ZERO : agent.getTotalRecharge();
        BigDecimal next = cur.add(amount);

        Agent patch = new Agent();
        patch.setId(agent.getId());
        patch.setTotalRecharge(next);
        agentMapper.updateById(patch);
        agent.setTotalRecharge(next);

        return promoteIfEligible(agent);
    }

    private Map<String, Object> toMap(AgentTier t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("level", t.getLevel());
        m.put("name", t.getName());
        m.put("code", t.getCode());
        m.put("discount", t.getDiscount());
        m.put("max_batch", t.getMaxBatch());
        m.put("can_create_type", t.getCanCreateType());
        m.put("threshold", t.getThreshold());
        return m;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o).trim();
    }

    private static Integer toInt(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o)).intValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal dec(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return new BigDecimal(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}