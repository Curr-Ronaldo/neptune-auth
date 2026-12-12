package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
                    qw.eq(ClientUser::getId, -1L);   // 无命中，返回空
                } else {
                    qw.in(ClientUser::getId, uids);
                }
            }

            // 状态
            if (status != null && !status.isBlank() && !"all".equals(status)) {
                if ("active".equals(status)) {
                    qw.eq(ClientUser::getStatus, "active").eq(ClientUser::getEnabled, 1);
                } else if ("banned".equals(status)) {
                    qw.and(w -> w.eq(ClientUser::getStatus, "banned").or().eq(ClientUser::getEnabled, 0));
                } else if ("expired".equals(status)) {
                    qw.eq(ClientUser::getStatus, "active").eq(ClientUser::getEnabled, 1);
                }
            }
        }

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

        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> items = new ArrayList<>();
        int idx = (page - 1) * pageSize;
        for (ClientUser u : p.getRecords()) {
            idx++;
            List<AgentCard> cards = cardsByUser.getOrDefault(u.getId(), List.of());
            Map<String, Object> m = toRow(u, cards, typeNames, agentNames, now);
            m.put("seq", idx);
            items.add(m);
        }

        // "已过期" 是派生状态，需要后过滤时重查（数据量小时可接受）
        if ("expired".equals(status)) {
            items.removeIf(x -> !"expired".equals(x.get("status")));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("pages", Math.max(1, (int) Math.ceil((double) p.getTotal() / pageSize)));
        return out;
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
            m.put("unit_price", c.getUnitPrice());
            m.put("batch_id", c.getBatchId());
            m.put("type_name", typeNames.getOrDefault(c.getCardTypeId(), "—"));
            m.put("agent_name", agentNames.getOrDefault(c.getAgentId(), "#" + c.getAgentId()));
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
        out.put("status", u.getStatus());
        out.put("ban_reason", u.getBanReason());
        out.put("enabled", u.getEnabled());
        out.put("last_login_time", u.getLastLoginTime());
        out.put("last_login_ip", u.getLastLoginIp());
        out.put("last_heartbeat", u.getLastHeartbeat());
        out.put("last_heartbeat_ip", u.getLastHeartbeatIp());
        // 与列表一致的在线判定：最后心跳在 90 秒内
        out.put("online", u.getLastHeartbeat() != null
                && u.getLastHeartbeat().isAfter(LocalDateTime.now().minusSeconds(metaService.onlineWindowSeconds())));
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

    /** 封停 / 解封（支持到期自动解封） */
    @Transactional
    public Map<String, Object> setBanned(Long id, boolean banned, String reason, String expireAt) {
        ClientUser u = mustGet(id);
        u.setStatus(banned ? "banned" : "active");
        u.setBanReason(banned ? (reason == null || reason.isBlank() ? "管理员封停" : reason) : null);
        u.setEnabled(banned ? 0 : 1);
        // 到期时间存到 remark 前缀不方便，改用 ban 表
        if (banned && expireAt != null && !expireAt.isBlank()) {
            banMapper.insert(buildBan(id, u.getUsername(), reason, expireAt));
        }
        userMapper.updateById(u);

        int affected = 0;
        LocalDateTime now = LocalDateTime.now();
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, id));
        for (AgentCard c : cards) {
            if (banned) {
                if ("disabled".equals(c.getStatus())) continue;
                c.setStatus("disabled");
                c.setDisabledReason(u.getBanReason());
                c.setDisabledBy("admin");
            } else {
                if (!"disabled".equals(c.getStatus())) continue;
                boolean alive = c.getExpireTime() != null && c.getExpireTime().isAfter(now);
                c.setStatus(alive ? "activated" : "expired");
                c.setDisabledReason(null);
                c.setDisabledBy(null);
            }
            c.setUpdateBy("admin");
            cardMapper.updateById(c);
            affected++;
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
        ClientUser u = mustGet(id);
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, id)
                .in(AgentCard::getStatus, "activated", "expired", "unused"));
        if (cards.isEmpty()) throw new BusinessException("该用户名下没有可加时的卡", 404);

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

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("username", u.getUsername());
        out.put("affected", affected);
        out.put("days", days);
        out.put("reason", reason);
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
        ClientUser u = mustGet(id);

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

        // 到期时间：调整该用户名下所有有效卡
        if (expireAt != null && !expireAt.isBlank()) {
            LocalDateTime target = LocalDateTime.parse(
                    expireAt.trim().replace(' ', 'T').length() == 16
                            ? expireAt.trim().replace(' ', 'T') + ":00"
                            : expireAt.trim().replace(' ', 'T'));
            List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getUserId, id)
                    .in(AgentCard::getStatus, "activated", "expired", "unused"));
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

    private ClientUser mustGet(Long id) {
        ClientUser u = userMapper.selectById(id);
        if (u == null) throw new BusinessException("用户不存在", 404);
        return u;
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
            if (c.getUnitPrice() != null && c.getDurationDays() != null) {
                totalFee = totalFee.add(c.getUnitPrice()
                        .multiply(BigDecimal.valueOf(c.getDurationDays()))
                        .multiply(BigDecimal.valueOf(24)));
            }
            if (c.getAgentId() != null) {
                agentIds.add(c.getAgentId());
            } else if (cardCount > 0) {
                // 卡没有 agent_id：由超级管理员直接发放
                hasDirectCard = true;
            }
        }

        String status;
        if ("banned".equals(u.getStatus()) || (u.getEnabled() != null && u.getEnabled() == 0)
                || (cardCount > 0 && disabledCount == cardCount)) {
            status = "banned";
        } else if (aliveCount > 0) {
            status = "active";
        } else if (cardCount > 0) {
            status = "expired";
        } else {
            status = "idle";   // 未充值
        }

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
        // 在线判定：最后一次心跳在 90 秒内（客户端 60 秒一次心跳，留 30 秒余量）
        boolean online = u.getLastHeartbeat() != null &&
                u.getLastHeartbeat().isAfter(LocalDateTime.now().minusSeconds(metaService.onlineWindowSeconds()));
        m.put("online", online);
        m.put("remark", u.getRemark());
        m.put("create_time", u.getCreateTime());
        return m;
    }
}
