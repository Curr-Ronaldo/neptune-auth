package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.neptune.auth.common.BusinessException;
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
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 代理发展代理（下级）+ 给下级划拨额度。
 *
 * 规则：
 *   · 作者端创建的代理 = 总代理（parent_id 为空）；总代理创建的是分代理，逐级往下
 *   · 下级提卡价必须高于自己的提卡价（否则上级不赚钱）
 *   · 只有总代理能充值（充值码兑换），分代理只能由上级划拨
 */
@Service
public class AgentSubAgentService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentLedgerMapper ledgerMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AgentSubAgentService(AgentMapper agentMapper, AgentCardMapper cardMapper,
                                AgentLedgerMapper ledgerMapper) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.ledgerMapper = ledgerMapper;
    }

    /** 是否总代理（无上级） */
    public boolean isRoot(Agent a) {
        return a != null && a.getParentId() == null;
    }

    /** 直接下级列表 */
    public Map<String, Object> list(Long agentId) {
        List<Agent> kids = agentMapper.selectList(new LambdaQueryWrapper<Agent>()
                .eq(Agent::getParentId, agentId)
                .eq(Agent::getDeleted, 0)
                .orderByAsc(Agent::getId));

        List<Map<String, Object>> items = new ArrayList<>();
        for (Agent k : kids) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", k.getId());
            m.put("username", k.getUsername());
            m.put("unit_price", k.getUnitPrice());
            m.put("balance", k.getBalance());
            m.put("enabled", k.getEnabled());
            m.put("max_batch", k.getMaxBatch());
            m.put("create_time", k.getCreateTime());
            m.put("cards", cardMapper.selectCount(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getAgentId, k.getId())));
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    /**
     * 创建下级代理。
     *
     * @param subUnitPrice 下级的提卡单价（元/小时），必须高于自己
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

        BigDecimal selfPrice = parent.getUnitPrice() == null ? BigDecimal.ZERO : parent.getUnitPrice();
        if (subUnitPrice == null || subUnitPrice.compareTo(selfPrice) <= 0) {
            throw new BusinessException("下级提卡价必须高于你的提卡价 ¥" + selfPrice + "/小时");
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
        Agent self = agentMapper.selectById(agentId);
        if (self == null) {
            throw new BusinessException("代理不存在", 404);
        }
        Agent sub = agentMapper.selectById(subId);
        if (sub == null || sub.getDeleted() != null && sub.getDeleted() == 1) {
            throw new BusinessException("下级代理不存在", 404);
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

    /** 调整下级提卡价 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updatePrice(Long agentId, Long subId, BigDecimal unitPrice) {
        Agent self = agentMapper.selectById(agentId);
        Agent sub = agentMapper.selectById(subId);
        if (self == null || sub == null) {
            throw new BusinessException("代理不存在", 404);
        }
        if (sub.getParentId() == null || !sub.getParentId().equals(agentId)) {
            throw new BusinessException("只能调整直接下级的价格", 403);
        }
        if (unitPrice == null || unitPrice.compareTo(self.getUnitPrice() == null ? BigDecimal.ZERO : self.getUnitPrice()) <= 0) {
            throw new BusinessException("下级提卡价必须高于你的提卡价 ¥" + self.getUnitPrice() + "/小时");
        }
        agentMapper.update(null, new LambdaUpdateWrapper<Agent>()
                .eq(Agent::getId, subId)
                .set(Agent::getUnitPrice, unitPrice)
                .set(Agent::getUpdateBy, "agent:" + self.getUsername()));
        return Map.of("ok", true, "unit_price", unitPrice);
    }
}
