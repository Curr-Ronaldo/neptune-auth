package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.ClientBanMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端用户管理（Neptune 注册账号维度）。
 *
 * 列：用户名 / 当前卡密 / 绑定IP / 绑定机器码 / 到期时间 / 状态 / 注册时间
 */
@Service
public class AdminUserService {

    private final ClientUserMapper userMapper;
    private final AgentCardMapper cardMapper;
    private final AgentCardTypeMapper typeMapper;
    private final AgentMapper agentMapper;
    private final ClientBanMapper banMapper;
    private final ClientMetaService metaService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminUserService(ClientUserMapper userMapper,
                            AgentCardMapper cardMapper,
                            AgentCardTypeMapper typeMapper,
                            AgentMapper agentMapper,
                            ClientBanMapper banMapper, ClientMetaService metaService) {
        this.metaService = metaService;
        this.userMapper = userMapper;
        this.cardMapper = cardMapper;
        this.typeMapper = typeMapper;
        this.agentMapper = agentMapper;
        this.banMapper = banMapper;
    }

    /** 带到期时间的封禁记录（到期后由 checkBanned 自动失效） */
    private com.neptune.auth.domain.entity.ClientBan buildBan(Long userId, String username,
                                                              String reason, String expireAt) {
        com.neptune.auth.domain.entity.ClientBan b = new com.neptune.auth.domain.entity.ClientBan();
        b.setType("user");
        b.setValue(String.valueOf(userId));
        b.setReason(reason == null || reason.isBlank() ? "管理员封停" : reason);
        try {
            b.setExpireAt(LocalDateTime.parse(expireAt.trim().replace(' ', 'T')));
        } catch (Exception e) {
            b.setExpireAt(null);
        }
        b.setEnabled(1);
        b.setCreatedBy("admin");
        return b;
    }

    /**
     * 用户列表。
     *
     * @param userId  门户用户 ID（精确查询，优先于其他条件）
     * @param sortBy  排序字段：id / username / expire / status / create_time
     * @param sortDir asc / desc
     */
    public Map<String, Object> list(int page, int pageSize, String keyword, String status,
                                    Long userId, String sortBy, String sortDir,
                                    String name, String card, String bindIp,
                                    String machine, String loginIp,
                                    String regFrom, String regTo) {
        LocalDateTime now = LocalDateTime.now();
        LambdaQueryWrapper<ClientUser> qw = buildUserQuery(now, keyword, status, userId,
                name, card, bindIp, machine, loginIp, regFrom, regTo);

        // 排序
        boolean asc = "asc".equalsIgnoreCase(sortDir);
        switch (sortBy == null ? "" : sortBy) {
            case "username" -> qw.orderBy(true, asc, ClientUser::getUsername);
            case "create_time" -> qw.orderBy(true, asc, ClientUser::getCreateTime);
            case "id" -> qw.orderBy(true, asc, ClientUser::getId);
            default -> qw.orderByDesc(ClientUser::getId);
        }

        IPage<ClientUser> p = userMapper.selectPage(new Page<>(page, pageSize), qw);

        // 一次取全部有归属的卡，按 user 聚合
        List<AgentCard> allCards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .isNotNull(AgentCard::getUserId));
        Map<Long, List<AgentCard>> cardsByUser = new LinkedHashMap<>();
        for (AgentCard c : allCards) {
            cardsByUser.computeIfAbsent(c.getUserId(), k -> new ArrayList<>()).add(c);
        }

        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AgentCardType t : typeMapper.selectList(new LambdaQueryWrapper<>())) {
            typeNames.put(t.getId(), t.getName());
        }
        Map<Long, String> agentNames = new LinkedHashMap<>();
        for (Agent a : agentMapper.selectList(new LambdaQueryWrapper<>())) {
            agentNames.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        int idx = (page - 1) * pageSize;
        for (ClientUser u : p.getRecords()) {
            idx++;
            List<AgentCard> cards = cardsByUser.getOrDefault(u.getId(), List.of());
            Map<String, Object> m = toRow(u, cards, typeNames, agentNames, now);
            m.put("seq", idx);
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", buildSummary(userMapper.selectList(new LambdaQueryWrapper<>()), cardsByUser, now));
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("pages", Math.max(1, (int) Math.ceil((double) p.getTotal() / pageSize)));
        return out;
    }

    /** 当前用户筛选条件下的全部用户 ID，供表格“全选筛选结果”使用。 */
    public Map<String, Object> listIds(String keyword, String status, Long userId,
                                       String name, String card, String bindIp,
                                       String machine, String loginIp,
                                       String regFrom, String regTo) {
        LocalDateTime now = LocalDateTime.now();
        LambdaQueryWrapper<ClientUser> qw = buildUserQuery(now, keyword, status, userId,
                name, card, bindIp, machine, loginIp, regFrom, regTo);
        qw.select(ClientUser::getId).orderByAsc(ClientUser::getId);
        List<Long> ids = new ArrayList<>();
        for (ClientUser user : userMapper.selectList(qw)) ids.add(user.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ids", ids);
        out.put("total", ids.size());
        return out;
    }

    /** 批量封卡预览：只统计，不修改数据。 */
    public Map<String, Object> previewCardBan(Map<String, Object> body) {
        LocalDateTime now = LocalDateTime.now();
        List<Long> userIds = resolveBanUserIds(body, now);
        List<AgentCard> cards = resolveBanCards(userIds, asMap(body.get("card_filters")), now);
        int banable = 0;
        int skipped = 0;
        java.util.Set<Long> matchedUsers = new java.util.LinkedHashSet<>();
        for (AgentCard card : cards) {
            if (card.getUserId() != null) matchedUsers.add(card.getUserId());
            if (canBanCard(card)) banable++;
            else skipped++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target_users", userIds.size());
        out.put("cards", cards.size());
        out.put("banable", banable);
        out.put("skipped", skipped);
        out.put("users", matchedUsers.size());
        return out;
    }

    /** 批量封卡：按用户范围和卡密筛选条件统一封禁，已封禁和登录锁定的卡自动跳过。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> banCards(Map<String, Object> body, Long adminId) {
        LocalDateTime now = LocalDateTime.now();
        List<Long> userIds = resolveBanUserIds(body, now);
        List<AgentCard> cards = resolveBanCards(userIds, asMap(body.get("card_filters")), now);
        if (cards.size() > 5000) {
            throw new BusinessException("单次最多封禁 5000 张卡密，请缩小筛选范围");
        }
        String reason = str(body.get("reason"));
        if (reason == null || reason.isBlank()) reason = "管理员批量封卡";
        reason = reason.trim();
        if (reason.length() > 255) reason = reason.substring(0, 255);

        int affected = 0;
        int skipped = 0;
        java.util.Set<Long> affectedUsers = new java.util.LinkedHashSet<>();
        for (AgentCard card : cards) {
            if (!canBanCard(card)) {
                skipped++;
                continue;
            }
            cardMapper.update(null, new LambdaUpdateWrapper<AgentCard>()
                    .eq(AgentCard::getId, card.getId())
                    .set(AgentCard::getStatus, "disabled")
                    .set(AgentCard::getDisabledReason, reason)
                    .set(AgentCard::getDisabledBy, "admin")
                    .set(AgentCard::getDisabledByAdminId, adminId)
                    .set(AgentCard::getDisabledByAgentId, null)
                    .set(AgentCard::getUpdateBy, "admin")
                    .set(AgentCard::getUpdateTime, LocalDateTime.now()));
            affected++;
            if (card.getUserId() != null) affectedUsers.add(card.getUserId());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("affected_cards", affected);
        out.put("affected_users", affectedUsers.size());
        out.put("skipped_cards", skipped);
        out.put("matched_cards", cards.size());
        out.put("target_users", userIds.size());
        return out;
    }

    /** 批量加时预览：只统计，不修改数据。 */
    public Map<String, Object> previewCardExtend(Map<String, Object> body) {
        LocalDateTime now = LocalDateTime.now();
        List<Long> userIds = resolveBanUserIds(body, now);
        List<AgentCard> cards = resolveBanCards(userIds, asMap(body.get("card_filters")), now);
        int extendable = 0;
        int skipped = 0;
        java.util.Set<Long> matchedUsers = new java.util.LinkedHashSet<>();
        for (AgentCard card : cards) {
            if (card.getUserId() != null) matchedUsers.add(card.getUserId());
            if (canExtendCard(card)) extendable++;
            else skipped++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target_users", userIds.size());
        out.put("cards", cards.size());
        out.put("extendable", extendable);
        out.put("skipped", skipped);
        out.put("users", matchedUsers.size());
        return out;
    }

    /** 批量加时：按用户范围和卡密筛选条件统一增加有效期。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> extendCards(Map<String, Object> body, Long adminId) {
        Long daysRaw = longOrNull(body.get("days"));
        if (daysRaw == null || daysRaw <= 0) {
            throw new BusinessException("加时天数必须大于 0");
        }
        if (daysRaw > 3650) {
            throw new BusinessException("单次加时天数最多 3650 天");
        }
        int days = daysRaw.intValue();
        LocalDateTime now = LocalDateTime.now();
        List<Long> userIds = resolveBanUserIds(body, now);
        List<AgentCard> cards = resolveBanCards(userIds, asMap(body.get("card_filters")), now, true);
        if (cards.size() > 5000) {
            throw new BusinessException("单次最多加时 5000 张卡密，请缩小筛选范围");
        }
        String reason = str(body.get("reason"));
        if (reason == null || reason.isBlank()) reason = "管理员批量加时";
        reason = reason.trim();
        if (reason.length() > 255) reason = reason.substring(0, 255);

        int affected = 0;
        int skipped = 0;
        java.util.Set<Long> affectedUsers = new java.util.LinkedHashSet<>();
        for (AgentCard card : cards) {
            if (!canExtendCard(card)) {
                skipped++;
                continue;
            }
            LocalDateTime base = card.getExpireTime();
            if (base == null || base.isBefore(now)) base = now;
            LocalDateTime newExpire = base.plusDays(days);

            LambdaUpdateWrapper<AgentCard> update = new LambdaUpdateWrapper<AgentCard>()
                    .eq(AgentCard::getId, card.getId())
                    .set(AgentCard::getExpireTime, newExpire)
                    .set(AgentCard::getStatus, "activated")
                    .set(AgentCard::getUpdateBy, "admin")
                    .set(AgentCard::getUpdateTime, now);
            if (card.getActivatedTime() == null) {
                update.set(AgentCard::getActivatedTime, now);
            }
            cardMapper.update(null, update);
            affected++;
            if (card.getUserId() != null) affectedUsers.add(card.getUserId());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("affected_cards", affected);
        out.put("affected_users", affectedUsers.size());
        out.put("skipped_cards", skipped);
        out.put("matched_cards", cards.size());
        out.put("target_users", userIds.size());
        out.put("days", days);
        return out;
    }

    private List<Long> resolveBanUserIds(Map<String, Object> body, LocalDateTime now) {
        String scope = str(body.get("scope"));
        List<Long> selected = longList(body.get("user_ids"));
        if ("selected".equalsIgnoreCase(scope)) {
            if (selected.isEmpty()) throw new BusinessException("请选择目标用户");
            return selected;
        }
        if (!"filtered".equalsIgnoreCase(scope) && !selected.isEmpty()) return selected;

        Map<String, Object> f = asMap(body.get("filters"));
        LambdaQueryWrapper<ClientUser> qw = buildUserQuery(now,
                str(f.get("keyword")), str(f.get("status")), longOrNull(f.get("user_id")),
                str(f.get("name")), str(f.get("card")), str(f.get("bind_ip")),
                str(f.get("machine")), str(f.get("login_ip")),
                str(f.get("reg_from")), str(f.get("reg_to")));
        qw.select(ClientUser::getId).orderByAsc(ClientUser::getId);
        List<Long> ids = new ArrayList<>();
        for (ClientUser user : userMapper.selectList(qw)) ids.add(user.getId());
        return ids;
    }

    private List<AgentCard> resolveBanCards(List<Long> userIds, Map<String, Object> cf,
                                            LocalDateTime now) {
        return resolveBanCards(userIds, cf, now, false);
    }

    private List<AgentCard> resolveBanCards(List<Long> userIds, Map<String, Object> cf,
                                            LocalDateTime now, boolean forUpdate) {
        if (userIds.isEmpty()) return List.of();
        LambdaQueryWrapper<AgentCard> qw = new LambdaQueryWrapper<>();
        qw.in(AgentCard::getUserId, userIds);

        List<Long> typeIds = longList(cf.get("card_type_ids"));
        if (!typeIds.isEmpty()) qw.in(AgentCard::getCardTypeId, typeIds);
        List<Long> agentIds = longList(cf.get("agent_ids"));
        if (!agentIds.isEmpty()) qw.in(AgentCard::getAgentId, agentIds);
        List<String> statuses = stringList(cf.get("statuses"));
        if (!statuses.isEmpty()) qw.in(AgentCard::getStatus, statuses);

        String keyword = str(cf.get("keyword"));
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(AgentCard::getCode, k).or().like(AgentCard::getMachineCode, k));
        }
        LocalDateTime createdFrom = parseDateTime(str(cf.get("created_from")), false);
        LocalDateTime createdTo = parseDateTime(str(cf.get("created_to")), true);
        LocalDateTime activatedFrom = parseDateTime(str(cf.get("activated_from")), false);
        LocalDateTime activatedTo = parseDateTime(str(cf.get("activated_to")), true);
        LocalDateTime expireFrom = parseDateTime(str(cf.get("expire_from")), false);
        LocalDateTime expireTo = parseDateTime(str(cf.get("expire_to")), true);
        if (createdFrom != null) qw.ge(AgentCard::getCreateTime, createdFrom);
        if (createdTo != null) qw.le(AgentCard::getCreateTime, createdTo);
        if (activatedFrom != null) qw.ge(AgentCard::getActivatedTime, activatedFrom);
        if (activatedTo != null) qw.le(AgentCard::getActivatedTime, activatedTo);
        if (expireFrom != null) qw.ge(AgentCard::getExpireTime, expireFrom);
        if (expireTo != null) qw.le(AgentCard::getExpireTime, expireTo);

        Long remainMin = longOrNull(cf.get("remain_min"));
        Long remainMax = longOrNull(cf.get("remain_max"));
        if (remainMin != null) qw.ge(AgentCard::getExpireTime, now.plusDays(remainMin));
        if (remainMax != null) qw.le(AgentCard::getExpireTime, now.plusDays(remainMax));

        qw.orderByAsc(AgentCard::getId);
        if (forUpdate) qw.last("FOR UPDATE");
        return cardMapper.selectList(qw);
    }

    private static boolean canBanCard(AgentCard card) {
        return card != null
                && !"disabled".equals(card.getStatus())
                && !"void".equals(card.getStatus())
                && !Integer.valueOf(1).equals(card.getLoginGuardLocked());
    }

    private static boolean canExtendCard(AgentCard card) {
        return card != null
                && !Integer.valueOf(1).equals(card.getLoginGuardLocked())
                && ("unused".equals(card.getStatus())
                || "activated".equals(card.getStatus())
                || "expired".equals(card.getStatus()));
    }

    private static Map<String, Object> asMap(Object raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return out;
    }

    private static List<Long> longList(Object raw) {
        List<Long> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                Long value = longOrNull(item);
                if (value != null) out.add(value);
            }
        } else if (raw != null) {
            for (String item : String.valueOf(raw).split(",")) {
                Long value = longOrNull(item);
                if (value != null) out.add(value);
            }
        }
        return out;
    }

    private static List<String> stringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) out.add(String.valueOf(item));
            }
        } else if (raw != null) {
            for (String item : String.valueOf(raw).split(",")) {
                if (!item.isBlank()) out.add(item.trim());
            }
        }
        return out;
    }

    private static Long longOrNull(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Number number) return number.longValue();
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String str(Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    private static LocalDateTime parseDateTime(String raw, boolean endOfDay) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().replace(' ', 'T');
        try {
            if (s.length() == 10) {
                LocalDate date = LocalDate.parse(s);
                return endOfDay ? date.atTime(23, 59, 59, 999_999_000) : date.atStartOfDay();
            }
            return LocalDateTime.parse(s);
        } catch (Exception e) {
            throw new BusinessException("时间格式不正确：" + raw);
        }
    }

    private LambdaQueryWrapper<ClientUser> buildUserQuery(LocalDateTime now,
                                                          String keyword, String status,
                                                          Long userId, String name,
                                                          String card, String bindIp,
                                                          String machine, String loginIp,
                                                          String regFrom, String regTo) {
        LambdaQueryWrapper<ClientUser> qw = new LambdaQueryWrapper<>();

        // ID 精确查询优先，忽略其他条件
        if (userId != null) {
            qw.eq(ClientUser::getId, userId);
        } else {
            // 主搜索框
            if (keyword != null && !keyword.isBlank()) {
                String k = keyword.trim();
                qw.and(w -> w.like(ClientUser::getUsername, k)
                        .or().like(ClientUser::getMachineCode, k)
                        .or().like(ClientUser::getLastLoginIp, k));
            }

            // 高级筛选
            if (name != null && !name.isBlank()) {
                qw.like(ClientUser::getUsername, name.trim());
            }
            if (machine != null && !machine.isBlank()) {
                qw.like(ClientUser::getMachineCode, machine.trim());
            }
            if (bindIp != null && !bindIp.isBlank()) {
                qw.like(ClientUser::getRegisterIp, bindIp.trim());
            }
            if (loginIp != null && !loginIp.isBlank()) {
                qw.like(ClientUser::getLastLoginIp, loginIp.trim());
            }
            if (regFrom != null && !regFrom.isBlank()) {
                qw.ge(ClientUser::getCreateTime, regFrom.trim() + " 00:00:00");
            }
            if (regTo != null && !regTo.isBlank()) {
                qw.le(ClientUser::getCreateTime, regTo.trim() + " 23:59:59");
            }

            // 卡密名称或卡号：先查卡表拿到 user_id 集合
            if (card != null && !card.isBlank()) {
                String c = card.trim();
                List<AgentCard> hit = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                        .select(AgentCard::getUserId)
                        .isNotNull(AgentCard::getUserId)
                        .and(w -> w.like(AgentCard::getCode, c)));
                java.util.Set<Long> uids = new java.util.LinkedHashSet<>();
                for (AgentCard hc : hit) uids.add(hc.getUserId());
                if (uids.isEmpty()) {
                    qw.eq(ClientUser::getId, -1L);
                } else {
                    qw.in(ClientUser::getId, uids);
                }
            }

            // 状态
            if (status != null && !status.isBlank() && !"all".equals(status)) {
                LocalDateTime onlineCutoff = now.minusSeconds(metaService.onlineWindowSeconds());
                if ("online".equals(status)) {
                    qw.isNotNull(ClientUser::getLastHeartbeat)
                            .gt(ClientUser::getLastHeartbeat, onlineCutoff);
                } else if ("offline".equals(status)) {
                    qw.and(w -> w.isNull(ClientUser::getLastHeartbeat)
                            .or().le(ClientUser::getLastHeartbeat, onlineCutoff));
                } else if ("active".equals(status)) {
                    qw.eq(ClientUser::getStatus, "active").eq(ClientUser::getEnabled, 1)
                            .and(w -> w.gt(ClientUser::getExpireTime, now)
                                    .or()
                                    .apply("EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id "
                                            + "AND c.status <> 'disabled' AND c.expire_time > {0})", now));
                } else if ("banned".equals(status)) {
                    qw.and(w -> w.eq(ClientUser::getStatus, "banned").or().eq(ClientUser::getEnabled, 0)
                            .or().apply("EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id) "
                                    + "AND NOT EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id "
                                    + "AND c.status <> 'disabled')"));
                } else if ("expired".equals(status)) {
                    qw.eq(ClientUser::getStatus, "active").eq(ClientUser::getEnabled, 1)
                            .and(w -> w.le(ClientUser::getExpireTime, now).or().isNull(ClientUser::getExpireTime))
                            .apply("NOT EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id "
                                    + "AND c.status <> 'disabled' AND c.expire_time > {0})", now)
                            .apply("(client_user.expire_time IS NOT NULL "
                                    + "OR EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id AND c.status <> 'disabled'))");
                } else if ("idle".equals(status)) {
                    qw.eq(ClientUser::getStatus, "active").eq(ClientUser::getEnabled, 1)
                            .isNull(ClientUser::getExpireTime)
                            .apply("NOT EXISTS (SELECT 1 FROM agent_card c WHERE c.user_id = client_user.id)");
                }
            }
        }
        return qw;
    }

    /** 用户详情 */
    public Map<String, Object> detail(Long id) {
        ClientUser u = mustGet(id);
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, id)
                .orderByDesc(AgentCard::getCreateTime));

        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AgentCardType t : typeMapper.selectList(new LambdaQueryWrapper<>())) {
            typeNames.put(t.getId(), t.getName());
        }
        Map<Long, String> agentNames = new LinkedHashMap<>();
        for (Agent a : agentMapper.selectList(new LambdaQueryWrapper<>())) {
            agentNames.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> cardList = new ArrayList<>();
        for (AgentCard c : cards) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("status", c.getStatus());
            m.put("duration_days", c.getDurationDays());
            m.put("duration_hours", c.getDurationHours());
            m.put("unit_price", c.getUnitPrice());
            m.put("batch_id", c.getBatchId());
            m.put("type_name", typeNames.getOrDefault(c.getCardTypeId(), "—"));
            m.put("agent_name", agentLabel(agentNames, c.getAgentId()));
            m.put("activated_time", c.getActivatedTime());
            m.put("expire_time", c.getExpireTime());
            m.put("disabled_reason", c.getDisabledReason());
            m.put("create_time", c.getCreateTime());
            cardList.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", u.getId());
        out.put("username", u.getUsername());
        out.put("machine_code", u.getMachineCode());
        LocalDateTime nowForStatus = LocalDateTime.now();
        int aliveCards = 0;
        int disabledCards = 0;
        for (AgentCard c : cards) {
            if ("disabled".equals(c.getStatus())) disabledCards++;
            else if (c.getExpireTime() != null && c.getExpireTime().isAfter(nowForStatus)) aliveCards++;
        }
        out.put("status", resolveStatus(u, u.getExpireTime(), cards.size(), aliveCards, disabledCards, nowForStatus));
        out.put("expire_time", u.getExpireTime());
        out.put("ban_reason", u.getBanReason());
        out.put("enabled", u.getEnabled());
        out.put("last_login_time", u.getLastLoginTime());
        out.put("last_login_ip", u.getLastLoginIp());
        out.put("last_heartbeat", u.getLastHeartbeat());
        out.put("last_heartbeat_ip", u.getLastHeartbeatIp());
        // 与列表一致的在线判定：最后心跳在 90 秒内
        out.put("online", isOnline(u, LocalDateTime.now()));
        out.put("register_ip", u.getRegisterIp());
        out.put("remark", u.getRemark());
        out.put("create_time", u.getCreateTime());
        out.put("cards", cardList);
        return out;
    }

    /** 管理员新增用户 */
    @Transactional
    public Map<String, Object> create(String username, String password, String machineCode, String remark) {
        if (username == null || !username.trim().matches("[a-zA-Z0-9_]{6,32}")) {
            throw new BusinessException("用户名只能包含字母、数字、下划线，6-32 位");
        }
        if (password == null || password.length() < 6) {
            throw new BusinessException("密码至少 6 位");
        }
        String name = username.trim();
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, name));
        if (exists != null && exists > 0) {
            throw new BusinessException("用户名已被占用");
        }

        ClientUser u = new ClientUser();
        u.setUsername(name);
        u.setPassword(encoder.encode(password));
        // 机器码全程由客户端自动绑定，管理端不允许手动填写
        u.setMachineCode("");
        u.setStatus("active");
        u.setEnabled(1);
        u.setRemark(remark);
        u.setDeleted(0);
        userMapper.insert(u);

        return Map.of("ok", true, "id", u.getId(), "username", u.getUsername());
    }

    /** 封停 / 解封（账号维度；卡密状态独立管理） */
    @Transactional
    public Map<String, Object> setBanned(Long id, boolean banned, String reason, String expireAt) {
        lockUser(id);
        ClientUser u = mustGet(id);
        String oldBanReason = u.getBanReason();
        u.setStatus(banned ? "banned" : "active");
        u.setBanReason(banned ? (reason == null || reason.isBlank() ? "管理员封停" : reason) : null);
        u.setEnabled(banned ? 0 : 1);
        // 到期时间存到 remark 前缀不方便，改用 ban 表
        if (banned && expireAt != null && !expireAt.isBlank()) {
            banMapper.insert(buildBan(id, u.getUsername(), reason, expireAt));
        }
        userMapper.updateById(u);

        int affected = 0;
        if (!banned) {
            // 兼容旧数据：旧版账号封禁会把名下卡密一起置为 disabled。
            // 解封时只恢复“随账号封禁”被禁用的卡，单独封卡/代理封卡/登录频率锁定的卡保持原样。
            List<AgentCard> legacyCards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getUserId, id)
                    .eq(AgentCard::getStatus, "disabled")
                    .eq(AgentCard::getDisabledBy, "admin")
                    .isNull(AgentCard::getDisabledByAdminId)
                    .isNull(AgentCard::getDisabledByAgentId)
                    .orderByAsc(AgentCard::getId).last("FOR UPDATE"));
            LocalDateTime now = LocalDateTime.now();
            for (AgentCard c : legacyCards) {
                if (oldBanReason != null && c.getDisabledReason() != null
                        && !oldBanReason.equals(c.getDisabledReason())) {
                    continue;
                }
                boolean alive = c.getExpireTime() != null && c.getExpireTime().isAfter(now);
                c.setStatus(alive ? "activated" : "expired");
                c.setDisabledReason(null);
                c.setDisabledBy(null);
                c.setDisabledByAgentId(null);
                c.setDisabledByAdminId(null);
                c.setUpdateBy("admin");
                cardMapper.updateById(c);
                affected++;
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("affected_cards", affected);
        return out;
    }

    /** 加时 */
    @Transactional
    public Map<String, Object> extend(Long id, int days, String reason) {
        if (days <= 0) throw new BusinessException("加时天数必须大于 0");
        lockUser(id);
        ClientUser u = mustGet(id);
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, id)
                .in(AgentCard::getStatus, "activated", "expired", "unused")
                .orderByAsc(AgentCard::getId).last("FOR UPDATE"));
        for (AgentCard c : cards) {
            if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                throw new BusinessException("请通过所属代理登录频率解封接口恢复");
            }
        }

        LocalDateTime now = LocalDateTime.now();
        int affected = 0;
        for (AgentCard c : cards) {
            LocalDateTime base = c.getExpireTime();
            if (base == null || base.isBefore(now)) base = now;
            c.setExpireTime(base.plusDays(days));
            if (!"activated".equals(c.getStatus())) {
                c.setStatus("activated");
                if (c.getActivatedTime() == null) c.setActivatedTime(now);
            }
            c.setUpdateBy("admin");
            cardMapper.updateById(c);
            affected++;
        }

        // 账号维度到期时间同步加时：卡密清空后这是唯一的到期来源
        LocalDateTime accountBase = u.getExpireTime();
        if (accountBase == null || accountBase.isBefore(now)) accountBase = now;
        u.setExpireTime(accountBase.plusDays(days));
        userMapper.updateById(u);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("username", u.getUsername());
        out.put("affected", affected);
        out.put("days", days);
        out.put("reason", reason);
        out.put("expire_time", u.getExpireTime());
        return out;
    }

    /** 重置密码 */
    public Map<String, Object> resetPassword(Long id, String password) {
        if (password == null || password.length() < 6) throw new BusinessException("新密码至少 6 位");
        ClientUser u = mustGet(id);
        u.setPassword(encoder.encode(password));
        userMapper.updateById(u);
        return Map.of("ok", true, "username", u.getUsername(), "password", password);
    }

    /**
     * 通用编辑（对应前端「编辑用户」弹窗）。
     * 所有字段都可选，只更新传了的。
     */
    @Transactional
    public Map<String, Object> update(Long id, String password, String machineCode,
                                      String expireAt, String status) {
        lockUser(id);
        ClientUser u = mustGet(id);
        if ((status != null && !status.isBlank()) || (expireAt != null && !expireAt.isBlank())) {
            List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getUserId, id).orderByAsc(AgentCard::getId).last("FOR UPDATE"));
            for (AgentCard c : cards) {
                if (Integer.valueOf(1).equals(c.getLoginGuardLocked())) {
                    throw new BusinessException("请通过所属代理登录频率解封接口恢复");
                }
            }
        }

        if (password != null && !password.isBlank()) {
            if (password.length() < 6) throw new BusinessException("新密码至少 6 位");
            u.setPassword(encoder.encode(password));
        }

        // 空字符串表示解绑
        if (machineCode != null && !machineCode.isBlank()) {
            throw new BusinessException("机器码由客户端首次登录自动绑定，不能手动填写；如需换机请点「解绑」");
        }
        if (machineCode != null && machineCode.isBlank()) {
            // 允许清空：等价于解绑全部设备
            u.setMachineCode(null);
        }

        if (status != null && !status.isBlank()) {
            boolean banned = "banned".equals(status);
            u.setStatus(banned ? "banned" : "active");
            u.setEnabled(banned ? 0 : 1);
            if (!banned) u.setBanReason(null);
        }

        userMapper.updateById(u);

        // 到期时间：同时写账号维度（卡密清空后这是唯一来源）与名下有效卡
        if (expireAt != null && !expireAt.isBlank()) {
            LocalDateTime target = LocalDateTime.parse(
                    expireAt.trim().replace(' ', 'T').length() == 16
                            ? expireAt.trim().replace(' ', 'T') + ":00"
                            : expireAt.trim().replace(' ', 'T'));
            u.setExpireTime(target);
            userMapper.updateById(u);
            List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getUserId, id)
                    .in(AgentCard::getStatus, "activated", "expired", "unused")
                .orderByAsc(AgentCard::getId).last("FOR UPDATE"));
            for (AgentCard c : cards) {
                c.setExpireTime(target);
                if (!"activated".equals(c.getStatus())) {
                    c.setStatus("activated");
                    if (c.getActivatedTime() == null) c.setActivatedTime(LocalDateTime.now());
                }
                c.setUpdateBy("admin");
                cardMapper.updateById(c);
            }
        }

        return Map.of("ok", true, "username", u.getUsername());
    }

    /** 充值记录（该用户的卡密消费轨迹） */
    public Map<String, Object> rechargeRecords(Long id) {
        mustGet(id);
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, id)
                .orderByDesc(AgentCard::getActivatedTime));

        Map<Long, String> typeNames = new LinkedHashMap<>();
        for (AgentCardType t : typeMapper.selectList(new LambdaQueryWrapper<>())) {
            typeNames.put(t.getId(), t.getName());
        }
        Map<Long, String> agentNames = new LinkedHashMap<>();
        for (Agent a : agentMapper.selectList(new LambdaQueryWrapper<>())) {
            agentNames.put(a.getId(), a.getUsername());
        }

        List<Map<String, Object>> items = new ArrayList<>();
        for (AgentCard c : cards) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("type_name", typeNames.getOrDefault(c.getCardTypeId(), "—"));
            m.put("agent_name", agentNames.getOrDefault(c.getAgentId(), "超级管理员"));
            m.put("duration_days", c.getDurationDays());
            m.put("duration_hours", c.getDurationHours());
            m.put("unit_price", c.getUnitPrice());
            m.put("activated_time", c.getActivatedTime());
            m.put("expire_time", c.getExpireTime());
            m.put("status", c.getStatus());
            items.add(m);
        }
        return Map.of("items", items, "total", items.size());
    }

    /** 改备注 */
    public Map<String, Object> updateRemark(Long id, String remark) {
        ClientUser u = mustGet(id);
        u.setRemark(remark);
        userMapper.updateById(u);
        return Map.of("ok", true);
    }

    /** 换绑 / 清空机器码 */
    public Map<String, Object> rebind(Long id, String machineCode) {
        ClientUser u = mustGet(id);
        // 机器码全程由客户端自动绑定，管理端不允许手动填写
        u.setMachineCode("");
        userMapper.updateById(u);
        return Map.of("ok", true, "machine_code", u.getMachineCode());
    }

    /** 删除账号（软删） */
    public Map<String, Object> delete(Long id) {
        ClientUser u = mustGet(id);
        u.setDeleted(1);
        userMapper.updateById(u);
        return Map.of("ok", true);
    }

    // ── 工具 ────────────────────────────────────────────────────────

    private void lockUser(Long id) {
        ClientUser locked = userMapper.selectOne(new LambdaQueryWrapper<ClientUser>()
                .select(ClientUser::getId).eq(ClientUser::getId, id).last("FOR UPDATE"));
        if (locked == null) throw new BusinessException("用户不存在", 404);
    }

    private ClientUser mustGet(Long id) {
        ClientUser u = userMapper.selectById(id);
        if (u == null) throw new BusinessException("用户不存在", 404);
        return u;
    }

    private boolean isOnline(ClientUser u, LocalDateTime now) {
        return u.getLastHeartbeat() != null
                && u.getLastHeartbeat().isAfter(now.minusSeconds(metaService.onlineWindowSeconds()));
    }

    private static String resolveStatus(ClientUser u, LocalDateTime accountExpire,
                                        int cardCount, int aliveCount, int disabledCount,
                                        LocalDateTime now) {
        if ("banned".equals(u.getStatus()) || (u.getEnabled() != null && u.getEnabled() == 0)
                || (cardCount > 0 && disabledCount == cardCount)) {
            return "banned";
        }
        if (aliveCount > 0) return "active";
        if (accountExpire != null && accountExpire.isAfter(now)) return "active";
        if (cardCount > 0 || accountExpire != null) return "expired";
        return "idle";
    }

    private Map<String, Object> buildSummary(List<ClientUser> users,
                                             Map<Long, List<AgentCard>> cardsByUser,
                                             LocalDateTime now) {
        long online = 0;
        long active = 0;
        long expired = 0;
        long banned = 0;
        long idle = 0;
        for (ClientUser u : users) {
            if (isOnline(u, now)) online++;
            List<AgentCard> cards = cardsByUser.getOrDefault(u.getId(), List.of());
            int aliveCount = 0;
            int disabledCount = 0;
            for (AgentCard c : cards) {
                if ("disabled".equals(c.getStatus())) disabledCount++;
                if (c.getExpireTime() != null && c.getExpireTime().isAfter(now)
                        && !"disabled".equals(c.getStatus())) {
                    aliveCount++;
                }
            }
            switch (resolveStatus(u, u.getExpireTime(), cards.size(), aliveCount, disabledCount, now)) {
                case "active" -> active++;
                case "expired" -> expired++;
                case "banned" -> banned++;
                default -> idle++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", users.size());
        out.put("online", online);
        out.put("offline", users.size() - online);
        out.put("active", active);
        out.put("expired", expired);
        out.put("banned", banned);
        out.put("idle", idle);
        return out;
    }

    private Map<String, Object> toRow(ClientUser u, List<AgentCard> cards,
                                      Map<Long, String> typeNames,
                                      Map<Long, String> agentNames, LocalDateTime now) {
        int cardCount = cards.size();
        int aliveCount = 0;
        int disabledCount = 0;
        LocalDateTime maxExpire = null;
        AgentCard latestCard = null;
        BigDecimal totalFee = BigDecimal.ZERO;
        java.util.Set<Long> agentIds = new java.util.LinkedHashSet<>();
        boolean hasDirectCard = false;

        for (AgentCard c : cards) {
            if ("disabled".equals(c.getStatus())) disabledCount++;
            boolean alive = c.getExpireTime() != null && c.getExpireTime().isAfter(now)
                    && !"disabled".equals(c.getStatus());
            if (alive) aliveCount++;

            if (c.getExpireTime() != null && (maxExpire == null || c.getExpireTime().isAfter(maxExpire))) {
                maxExpire = c.getExpireTime();
                latestCard = c;
            }
            if (c.getUnitPrice() != null) {
                totalFee = totalFee.add(c.getUnitPrice()
                        .multiply(BigDecimal.valueOf(c.totalHours())));
            }
            if (c.getAgentId() != null) {
                agentIds.add(c.getAgentId());
            } else if (cardCount > 0) {
                // 卡没有 agent_id：由超级管理员直接发放
                hasDirectCard = true;
            }
        }

        // 到期时间以「账号到期时间」与「名下最晚卡到期时间」取最大；
        // 卡密被清空后仍有账号维度到期时间，不再显示 "-"。
        LocalDateTime accountExpire = u.getExpireTime();
        if (accountExpire != null && (maxExpire == null || accountExpire.isAfter(maxExpire))) {
            maxExpire = accountExpire;
        }

        String status = resolveStatus(u, accountExpire, cardCount, aliveCount, disabledCount, now);

        List<String> agents = new ArrayList<>();
        for (Long aid : agentIds) {
            agents.add(agentNames.getOrDefault(aid, "#" + aid));
        }
        if (agents.isEmpty()) {
            agents.add("超级管理员");
        }

        // 当前卡密：取到期时间最晚的那张
        Map<String, Object> currentCard = null;
        if (latestCard != null) {
            currentCard = new LinkedHashMap<>();
            currentCard.put("code", latestCard.getCode());
            currentCard.put("type_name", typeNames.getOrDefault(latestCard.getCardTypeId(), "—"));
            currentCard.put("duration_days", latestCard.getDurationDays());
            currentCard.put("duration_hours", latestCard.getDurationHours());
            currentCard.put("expire_time", latestCard.getExpireTime());
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("machine_code", u.getMachineCode());
        m.put("status", status);
        m.put("card_count", cardCount);
        m.put("alive_count", aliveCount);
        m.put("total_fee", totalFee);
        m.put("max_expire", maxExpire);
        m.put("current_card", currentCard);
        m.put("agents", agents);
        m.put("last_login_time", u.getLastLoginTime());
        m.put("last_login_ip", u.getLastLoginIp());
        m.put("last_heartbeat", u.getLastHeartbeat());
        boolean online = isOnline(u, now);
        m.put("online", online);
        m.put("remark", u.getRemark());
        m.put("create_time", u.getCreateTime());
        return m;
    }

    /** 与平台卡约定一致：不存在代理记录的平台卡（agent_id=1）统一显示为「平台」 */
    private static String agentLabel(Map<Long, String> agents, Long agentId) {
        if (agentId == null || agentId == 0L) return "平台";
        String name = agents.get(agentId);
        if (name != null) return name;
        return agentId == 1L ? "平台" : "#" + agentId;
    }
}
