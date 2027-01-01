package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentGenerateBatch;
import com.neptune.auth.domain.entity.AgentRechargeCode;
import com.neptune.auth.domain.entity.AgentRedeemOrder;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 管理端只读查询：卡密、批次、领取记录、验证日志、在线会话。
 */
@Service
public class AdminQueryService {

    private final AgentMapper agentMapper;
    private final AgentCardMapper cardMapper;
    private final AgentCardTypeMapper typeMapper;
    private final AgentGenerateBatchMapper batchMapper;
    private final AgentRedeemOrderMapper redeemMapper;
    private final AgentRechargeCodeMapper codeMapper;
    private final ClientUserMapper userMapper;

    public AdminQueryService(AgentMapper agentMapper,
                             AgentCardMapper cardMapper,
                             AgentCardTypeMapper typeMapper,
                             AgentGenerateBatchMapper batchMapper,
                             AgentRedeemOrderMapper redeemMapper,
                             AgentRechargeCodeMapper codeMapper,
                             ClientUserMapper userMapper) {
        this.agentMapper = agentMapper;
        this.cardMapper = cardMapper;
        this.typeMapper = typeMapper;
        this.batchMapper = batchMapper;
        this.redeemMapper = redeemMapper;
        this.codeMapper = codeMapper;
        this.userMapper = userMapper;
    }

    /** 兑换到这些卡密的用户 id → 用户名（一次查出，避免 N+1） */
    private Map<Long, String> userNames(java.util.Collection<Long> ids) {
        java.util.Set<Long> wanted = new java.util.HashSet<>();
        for (Long id : ids) if (id != null) wanted.add(id);
        if (wanted.isEmpty()) return new LinkedHashMap<>();
        Map<Long, String> out = new LinkedHashMap<>();
        List<ClientUser> rows = userMapper.selectBatchIds(wanted);
        if (rows == null) return out;
        for (ClientUser u : rows) {
            out.put(u.getId(), u.getUsername());
        }
        return out;
    }

    private Map<Long, String> agentNames() {
        return agentMapper.selectList(new LambdaQueryWrapper<>()).stream()
                .collect(Collectors.toMap(Agent::getId, Agent::getUsername, (a, b) -> a, LinkedHashMap::new));
    }

    // ══ 全网卡密 ══════════════════════════════════════════════════

    public Map<String, Object> cards(int page, int pageSize, String keyword, String status,
                                     Long agentId, Long typeId, String batchId,
                                     LocalDate createdFrom, LocalDate createdTo) {
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new BusinessException("开始日期不能晚于结束日期");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime createdFromTime = createdFrom == null ? null : createdFrom.atStartOfDay();
        LocalDateTime createdUntil = createdTo == null ? null : createdTo.plusDays(1).atStartOfDay();
        LambdaQueryWrapper<AgentCard> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(AgentCard::getCode, k)
                    .or().like(AgentCard::getMachineCode, k));
        }
        if (status != null && !status.isBlank() && !"all".equals(status)) {
            if ("expiring".equals(status)) {
                qw.eq(AgentCard::getStatus, "activated")
                        .gt(AgentCard::getExpireTime, now)
                        .le(AgentCard::getExpireTime, now.plusDays(3));
            } else if ("expired".equals(status)) {
                qw.and(w -> w.eq(AgentCard::getStatus, "expired")
                        .or().eq(AgentCard::getStatus, "activated")
                        .le(AgentCard::getExpireTime, now));
            } else if ("activated".equals(status)) {
                qw.in(AgentCard::getStatus, List.of("activated", "expired"));
            } else if ("disabled".equals(status)) {
                qw.in(AgentCard::getStatus, List.of("disabled", "void"));
            } else {
                qw.eq(AgentCard::getStatus, status);
            }
        }
        if (agentId != null) qw.eq(AgentCard::getAgentId, agentId);
        if (typeId != null) qw.eq(AgentCard::getCardTypeId, typeId);
        if (batchId != null && !batchId.isBlank()) qw.eq(AgentCard::getBatchId, batchId);
        if (createdFromTime != null) qw.ge(AgentCard::getCreateTime, createdFromTime);
        if (createdUntil != null) qw.lt(AgentCard::getCreateTime, createdUntil);
        qw.orderByDesc(AgentCard::getCreateTime);

        IPage<AgentCard> p = cardMapper.selectPage(new Page<>(page, pageSize), qw);
        Map<Long, String> agents = agentNames();
        Map<Long, String> types = typeMapper.selectList(new LambdaQueryWrapper<>()).stream()
                .collect(Collectors.toMap(AgentCardType::getId, AgentCardType::getName, (a, b) -> a, LinkedHashMap::new));
        Map<Long, String> users = userNames(p.getRecords().stream().map(AgentCard::getUserId).toList());

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCard c : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            String cardStatus = Integer.valueOf(1).equals(c.getLoginGuardLocked()) ? "disabled" : c.getStatus();
            if ("activated".equals(cardStatus) && c.getExpireTime() != null
                    && !c.getExpireTime().isAfter(now)) {
                cardStatus = "expired";
            } else if ("void".equals(cardStatus)) {
                cardStatus = "disabled";
            }
            m.put("status", cardStatus);
            m.put("agent_id", c.getAgentId());
            m.put("agent_name", agentLabel(agents, c.getAgentId()));
            m.put("type_name", types.getOrDefault(c.getCardTypeId(), "—"));
            m.put("batch_id", c.getBatchId());
            m.put("duration_days", c.getDurationDays());
            m.put("duration_hours", c.getDurationHours());
            m.put("unit_price", c.getUnitPrice());
            m.put("machine_code", c.getMachineCode());
            m.put("redeemed_count", c.getRedeemedCount());
            m.put("user_id", c.getUserId());
            m.put("user_name", c.getUserId() == null ? null : users.get(c.getUserId()));
            m.put("activated_time", c.getActivatedTime());
            m.put("expire_time", c.getExpireTime());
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
            BigDecimal unitPrice = c.getUnitPrice() == null ? BigDecimal.ZERO : c.getUnitPrice();
            m.put("residual_value", unitPrice.multiply(remainHours).setScale(2, RoundingMode.HALF_UP));
            m.put("last_redeem_time", c.getLastRedeemTime());
            m.put("disabled_reason", c.getDisabledReason());
            m.put("disabled_by", c.getDisabledBy());
            m.put("disabled_by_agent_id", c.getDisabledByAgentId());
            m.put("disabled_by_admin_id", c.getDisabledByAdminId());
            m.put("login_guard_locked", c.getLoginGuardLocked());
            m.put("login_guard_reason", c.getLoginGuardReason());
            m.put("login_guard_by", c.getLoginGuardBy());
            m.put("create_time", c.getCreateTime());
            m.put("alive", c.getExpireTime() != null && c.getExpireTime().isAfter(now)
                    && "activated".equals(c.getStatus())
                    && !Integer.valueOf(1).equals(c.getLoginGuardLocked()));
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("summary", cardMapper.cardStatusSummary(agentId, createdFromTime, createdUntil, now));
        return out;
    }

    // ══ 卡密类型（平台级）════════════════════════════════════════

    public Map<String, Object> cardTypes(String keyword) {
        return cardTypes(keyword, false);
    }

    /** platformOnly=true 时只返回平台自有卡型（agent_id=0），供管理端卡密类型页使用 */
    public Map<String, Object> cardTypes(String keyword, boolean platformOnly) {
        LambdaQueryWrapper<AgentCardType> qw = new LambdaQueryWrapper<>();
        if (platformOnly) {
            qw.and(w -> w.eq(AgentCardType::getAgentId, 0L).or().isNull(AgentCardType::getAgentId));
        }
        if (keyword != null && !keyword.isBlank()) {
            qw.and(w -> w.like(AgentCardType::getName, keyword.trim())
                    .or().like(AgentCardType::getPrefix, keyword.trim()));
        }
        qw.orderByAsc(AgentCardType::getSortOrder).orderByAsc(AgentCardType::getId);

        Map<Long, String> agents = agentNames();
        List<AgentCardType> all = typeMapper.selectList(qw);

        // 每个类型下的卡的库存：管理端只统计平台自己生成的卡，代理持有的同类型卡不计入
        Map<Long, Long> stockMap = new LinkedHashMap<>();
        LambdaQueryWrapper<AgentCard> stockQw = new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getStatus, "unused");
        if (platformOnly) {
            stockQw.eq(AgentCard::getAgentId, 1L);
        }
        for (AgentCard c : cardMapper.selectList(stockQw)) {
            stockMap.merge(c.getCardTypeId(), 1L, Long::sum);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCardType t : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.getId());
            m.put("agent_id", t.getAgentId());
            m.put("creator", t.getAgentId() == null || t.getAgentId() == 0
                    ? "平台" : agents.getOrDefault(t.getAgentId(), "#" + t.getAgentId()));
            m.put("name", t.getName());
            m.put("prefix", t.getPrefix());
            m.put("duration_days", t.getDurationDays());
            m.put("duration_hours", t.getDurationHours());
            m.put("total_hours", t.totalHours());
            m.put("points_per_day", t.getPointsPerDay());
            m.put("unit_price", t.getUnitPrice());
            m.put("original_price", t.getOriginalPrice());
            m.put("enabled", t.getEnabled());
            m.put("once_per_machine", t.getOncePerMachine() == null ? 0 : t.getOncePerMachine());
            m.put("remark", t.getRemark());
            m.put("sort_order", t.getSortOrder());
            m.put("stock", stockMap.getOrDefault(t.getId(), 0L));
            m.put("create_time", t.getCreateTime());

            // 与代理端 CardTypeService.toMap 保持一致：整卡价 = 单价 × 总小时数
            if (t.getUnitPrice() != null) {
                java.math.BigDecimal hours = java.math.BigDecimal.valueOf(t.totalHours());
                m.put("price", t.getUnitPrice().multiply(hours)
                        .setScale(2, java.math.RoundingMode.HALF_UP));
                if (t.getOriginalPrice() != null) {
                    m.put("original_total", t.getOriginalPrice().multiply(hours)
                            .setScale(2, java.math.RoundingMode.HALF_UP));
                }
                if (t.getPointsPerDay() != null) {
                    m.put("points_cost", t.getPointsPerDay()
                            .multiply(hours)
                            .setScale(2, java.math.RoundingMode.HALF_UP));
                }
            }
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    // ══ 生成批次 ══════════════════════════════════════════════════

    public Map<String, Object> batches(int page, int pageSize, Long agentId, String batchId) {
        LambdaQueryWrapper<AgentGenerateBatch> qw = new LambdaQueryWrapper<>();
        if (agentId != null) qw.eq(AgentGenerateBatch::getAgentId, agentId);
        if (batchId != null && !batchId.isBlank()) qw.eq(AgentGenerateBatch::getBatchId, batchId);
        qw.orderByDesc(AgentGenerateBatch::getCreateTime);

        IPage<AgentGenerateBatch> p = batchMapper.selectPage(new Page<>(page, pageSize), qw);
        Map<Long, String> agents = agentNames();
        Map<Long, String> types = typeMapper.selectList(new LambdaQueryWrapper<>()).stream()
                .collect(Collectors.toMap(AgentCardType::getId, AgentCardType::getName, (a, b) -> a, LinkedHashMap::new));

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentGenerateBatch b : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.getId());
            m.put("batch_id", b.getBatchId());
            m.put("agent_id", b.getAgentId());
            m.put("agent_name", agentLabel(agents, b.getAgentId()));
            m.put("card_type_id", b.getCardTypeId());
            m.put("card_type_name", types.getOrDefault(b.getCardTypeId(), ""));
            m.put("count", b.getCards());
            m.put("duration_days", b.getDaysEach());
            m.put("hours_each", b.getHoursEach());
            m.put("unit_price", b.getUnitPrice());
            m.put("total_cost", b.getAmount());
            m.put("remark", b.getRemark());
            m.put("create_time", b.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    // ══ 领取记录 / 验证日志 ═══════════════════════════════════════

    public Map<String, Object> redeems(int page, int pageSize, String keyword, String result,
                                       Long agentId, String from, String to) {
        return redeems(page, pageSize, keyword, result, agentId, from, to, null, null);
    }

    /** 领取记录（支持按订单号 / 卡密编码精确筛选） */
    public Map<String, Object> redeems(int page, int pageSize, String keyword, String result,
                                       Long agentId, String from, String to,
                                       String orderNo, String cardCode) {
        LambdaQueryWrapper<AgentRedeemOrder> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(AgentRedeemOrder::getMachineCode, k)
                    .or().like(AgentRedeemOrder::getClientIp, k)
                    .or().like(AgentRedeemOrder::getOrderNo, k)
                    .or().like(AgentRedeemOrder::getCardCode, k));
        }
        if (orderNo != null && !orderNo.isBlank()) {
            qw.like(AgentRedeemOrder::getOrderNo, orderNo.trim());
        }
        if (cardCode != null && !cardCode.isBlank()) {
            qw.like(AgentRedeemOrder::getCardCode, cardCode.trim());
        }
        if (agentId != null) qw.eq(AgentRedeemOrder::getAgentId, agentId);
        LocalDateTime f = parseTime(from);
        LocalDateTime t = parseTime(to);
        if (f != null) qw.ge(AgentRedeemOrder::getCreateTime, f);
        if (t != null) qw.le(AgentRedeemOrder::getCreateTime, t);
        qw.orderByDesc(AgentRedeemOrder::getCreateTime);

        IPage<AgentRedeemOrder> p = redeemMapper.selectPage(new Page<>(page, pageSize), qw);
        Map<Long, String> agents = agentNames();

        // 卡号映射
        List<Long> cardIds = p.getRecords().stream()
                .map(AgentRedeemOrder::getCardId).filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, String> cardCodes = new LinkedHashMap<>();
        if (!cardIds.isEmpty()) {
            for (AgentCard c : cardMapper.selectBatchIds(cardIds)) {
                cardCodes.put(c.getId(), c.getCode());
            }
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentRedeemOrder r : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            // 订单号：前端「订单号 / 领取时间」列与详情抽屉都用它
            m.put("order_no", r.getOrderNo());
            m.put("card_type_id", r.getCardTypeId());
            m.put("card_type_name", r.getCardTypeName());
            m.put("create_time", r.getCreateTime());
            m.put("machine_code", r.getMachineCode());
            m.put("card_id", r.getCardId());
            m.put("card_code", cardCodes.getOrDefault(r.getCardId(), "—"));
            m.put("client_ip", r.getClientIp());
            m.put("result", r.getResult());
            m.put("success", "ok".equalsIgnoreCase(r.getResult()) || "success".equalsIgnoreCase(r.getResult()) ? 1 : 0);
            m.put("message", r.getMessage());
            m.put("agent_id", r.getAgentId());
            m.put("agent_name", r.getAgentId() == null ? "—"
                    : agents.getOrDefault(r.getAgentId(), "#" + r.getAgentId()));
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    // ══ 在线会话 ══════════════════════════════════════════════════

    /** 近 N 分钟内有验证请求的卡（按机器码去重） */
    public Map<String, Object> sessions(int minutes) {
        LocalDateTime since = LocalDateTime.now().minusMinutes(Math.max(1, minutes));
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .isNotNull(AgentCard::getLastRedeemTime)
                .ge(AgentCard::getLastRedeemTime, since)
                .ne(AgentCard::getMachineCode, "")
                .orderByDesc(AgentCard::getLastRedeemTime));

        Map<Long, String> agents = agentNames();
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> items = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();

        for (AgentCard c : cards) {
            if (!seen.add(c.getMachineCode())) continue;   // 同机器只留最新那张
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("machine_code", c.getMachineCode());
            m.put("card_code", c.getCode());
            m.put("last_redeem_time", c.getLastRedeemTime());
            m.put("expire_time", c.getExpireTime());
            m.put("status", c.getStatus());
            m.put("agent_name", agentLabel(agents, c.getAgentId()));
            long mins = c.getExpireTime() == null ? 0
                    : java.time.Duration.between(now, c.getExpireTime()).toMinutes();
            m.put("remain_minutes", Math.max(0, mins));
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        out.put("since_minutes", minutes);
        return out;
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    /** 与作者端平台卡密约定一致：不存在代理记录的平台/作者端卡密显示为“平台” */
    private static String agentLabel(Map<Long, String> agents, Long agentId) {
        if (agentId == null || agentId == 0L) return "平台";
        String name = agents.get(agentId);
        if (name != null) return name;
        return agentId == 1L ? "平台" : "#" + agentId;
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
