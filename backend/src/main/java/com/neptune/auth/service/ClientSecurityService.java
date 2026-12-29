package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientBan;
import com.neptune.auth.domain.entity.ClientLoginLog;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.ClientBanMapper;
import com.neptune.auth.mapper.ClientLoginLogMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端安全：黑名单、会话、登录日志。
 */
@Service
public class ClientSecurityService {

    private final ClientBanMapper banMapper;
    private final ClientSessionMapper sessionMapper;
    private final ClientLoginLogMapper loginLogMapper;
    private final ClientUserMapper userMapper;
    private final SecureRandom rnd = new SecureRandom();

    public ClientSecurityService(ClientBanMapper banMapper,
                                 ClientSessionMapper sessionMapper,
                                 ClientLoginLogMapper loginLogMapper,
                                 ClientUserMapper userMapper) {
        this.banMapper = banMapper;
        this.sessionMapper = sessionMapper;
        this.loginLogMapper = loginLogMapper;
        this.userMapper = userMapper;
    }

    // ══ 黑名单 ═════════════════════════════════════════════════════

    public Map<String, Object> bans(int page, int pageSize, String type, String keyword) {
        LambdaQueryWrapper<ClientBan> qw = new LambdaQueryWrapper<>();
        if (type != null && !type.isBlank() && !"all".equals(type)) {
            qw.eq(ClientBan::getType, type);
        }
        if (keyword != null && !keyword.isBlank()) {
            qw.like(ClientBan::getValue, keyword.trim());
        }
        qw.orderByDesc(ClientBan::getId);

        var p = banMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);
        LocalDateTime now = LocalDateTime.now();

        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientBan b : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.getId());
            m.put("type", b.getType());
            m.put("value", b.getValue());
            m.put("reason", b.getReason());
            m.put("expire_at", b.getExpireAt());
            m.put("enabled", b.getEnabled());
            m.put("created_by", b.getCreatedBy());
            m.put("create_time", b.getCreateTime());
            boolean expired = b.getExpireAt() != null && b.getExpireAt().isBefore(now);
            m.put("active", b.getEnabled() != null && b.getEnabled() == 1 && !expired);
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /** 加入黑名单 */
    public Map<String, Object> addBan(String type, String value, String reason,
                                      Integer days, String operator) {
        if (value == null || value.isBlank()) {
            throw new BusinessException("请填写要封禁的值");
        }
        if (!"user".equals(type)) {
            throw new BusinessException("黑名单只支持封禁账号（type=user）");
        }
        String v = value.trim();

        ClientBan exist = banMapper.selectOne(new LambdaQueryWrapper<ClientBan>()
                .eq(ClientBan::getType, type).eq(ClientBan::getValue, v));
        ClientBan b = exist == null ? new ClientBan() : exist;
        b.setType(type);
        b.setValue(v);
        b.setReason(reason);
        b.setExpireAt(days == null || days <= 0 ? null : LocalDateTime.now().plusDays(days));
        b.setEnabled(1);
        b.setCreatedBy(operator);

        if (exist == null) {
            banMapper.insert(b);
        } else {
            banMapper.updateById(b);
        }

        // 同步封停账号
        if (true) {
            try {
                Long uid = Long.parseLong(v);
                ClientUser u = userMapper.selectById(uid);
                if (u != null) {
                    u.setStatus("banned");
                    u.setBanReason(reason == null || reason.isBlank() ? "加入黑名单" : reason);
                    u.setEnabled(0);
                    userMapper.updateById(u);
                }
            } catch (NumberFormatException ignored) {
                // 非数字，不当 user_id 处理
            }
        }

        return Map.of("ok", true, "id", b.getId());
    }

    /** 解除封禁 */
    public Map<String, Object> removeBan(Long id) {
        ClientBan b = banMapper.selectById(id);
        if (b == null) throw new BusinessException("记录不存在", 404);
        b.setEnabled(0);
        banMapper.updateById(b);

        // user 类型同步解封
        if ("user".equals(b.getType())) {
            try {
                Long uid = Long.parseLong(b.getValue());
                ClientUser u = userMapper.selectById(uid);
                if (u != null && "banned".equals(u.getStatus())) {
                    u.setStatus("active");
                    u.setBanReason(null);
                    u.setEnabled(1);
                    userMapper.updateById(u);
                }
            } catch (NumberFormatException ignored) {
                // 忽略
            }
        }
        return Map.of("ok", true);
    }

    /**
     * 检查账号是否被封。
     *
     * 只按 user_id 判定 —— 不封设备、不封 IP：
     * 用户被封后可以直接注册新账号买新卡，不影响营收。
     *
     * 注册/首次登录时 userId 为 null，直接放行。
     */
    public String checkBanned(Long userId) {
        if (userId == null) return null;

        LocalDateTime now = LocalDateTime.now();
        List<ClientBan> list = banMapper.selectList(new LambdaQueryWrapper<ClientBan>()
                .eq(ClientBan::getType, "user")
                .eq(ClientBan::getValue, String.valueOf(userId))
                .eq(ClientBan::getEnabled, 1));

        for (ClientBan b : list) {
            if (b.getExpireAt() != null && b.getExpireAt().isBefore(now)) continue;
            return b.getReason() == null || b.getReason().isBlank() ? "账号已被封停" : b.getReason();
        }
        return null;
    }

    // ══ 会话 ═══════════════════════════════════════════════════════

    /** 在线会话列表（未过期、未踢） */
    public Map<String, Object> sessions(int page, int pageSize, boolean includeKicked) {
        LambdaQueryWrapper<ClientSession> qw = new LambdaQueryWrapper<>();
        if (!includeKicked) {
            qw.eq(ClientSession::getKicked, 0);
        }
        LocalDateTime now = LocalDateTime.now();
        qw.gt(ClientSession::getExpireAt, now);
        qw.orderByDesc(ClientSession::getLastSeen).orderByDesc(ClientSession::getId);

        var p = sessionMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);

        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientSession s : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId());
            m.put("session_id", s.getSessionId());
            m.put("user_id", s.getUserId());
            m.put("username", s.getUsername());
            m.put("hwid", s.getHwid());
            m.put("ip", s.getIp());
            m.put("card_id", s.getCardId());
            m.put("expire_at", s.getExpireAt());
            m.put("last_seen", s.getLastSeen());
            m.put("kicked", s.getKicked());
            m.put("kick_reason", s.getKickReason());
            m.put("create_time", s.getCreateTime());
            long mins = s.getExpireAt() == null ? 0
                    : java.time.Duration.between(now, s.getExpireAt()).toMinutes();
            m.put("remain_minutes", Math.max(0, mins));
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /** 踢下线 */
    @Transactional
    public Map<String, Object> kick(Long id, String reason) {
        ClientSession s = sessionMapper.selectById(id);
        if (s == null) throw new BusinessException("会话不存在", 404);
        s.setKicked(1);
        s.setKickReason(reason == null || reason.isBlank() ? "管理员踢下线" : reason);
        sessionMapper.updateById(s);
        return Map.of("ok", true);
    }

    /** 踢掉某用户的全部会话 */
    @Transactional
    public Map<String, Object> kickUser(Long userId, String reason) {
        List<ClientSession> list = sessionMapper.selectList(new LambdaQueryWrapper<ClientSession>()
                .eq(ClientSession::getUserId, userId)
                .eq(ClientSession::getKicked, 0));
        for (ClientSession s : list) {
            s.setKicked(1);
            s.setKickReason(reason == null || reason.isBlank() ? "管理员踢下线" : reason);
            sessionMapper.updateById(s);
        }
        markOffline(userId);
        return Map.of("ok", true, "kicked", list.size());
    }

    /**
     * 立刻标记离线：清掉 last_heartbeat。
     * 管理端"在线"是按 last_heartbeat 90 秒内算的，不清掉的话退出后还会显示在线最多 90 秒。
     * updateById 会跳过 null 字段，所以必须用 LambdaUpdateWrapper 显式 set null。
     */
    @Transactional
    public void markOffline(Long userId) {
        if (userId == null) return;
        userMapper.update(null, new LambdaUpdateWrapper<ClientUser>()
                .eq(ClientUser::getId, userId)
                .set(ClientUser::getLastHeartbeat, null));
    }

    /** 创建会话（客户端登录成功后调用）；devicePubkey 为空表示旧客户端/旧会话。 */
    public ClientSession createSession(Long userId, String username, String hwid, String ip,
                                       String userAgent, Long cardId, long ttlSeconds) {
        return createSession(userId, username, hwid, ip, userAgent, cardId, ttlSeconds, null);
    }

    public ClientSession createSession(Long userId, String username, String hwid, String ip,
                                       String userAgent, Long cardId, long ttlSeconds,
                                       String devicePubkey) {
        ClientSession s = new ClientSession();
        s.setSessionId(randomToken(32));
        s.setUserId(userId);
        s.setUsername(username);
        s.setHwid(hwid);
        s.setDevicePubkey(devicePubkey);
        s.setIp(ip);
        s.setUserAgent(userAgent != null && userAgent.length() > 250
                ? userAgent.substring(0, 250) : userAgent);
        s.setCardId(cardId);
        s.setExpireAt(LocalDateTime.now().plusSeconds(Math.max(1, ttlSeconds)));
        s.setLastSeen(LocalDateTime.now());
        s.setKicked(0);
        sessionMapper.insert(s);
        return s;
    }

    /** 心跳续期 */
    public void touch(String sessionId) {
        ClientSession s = sessionMapper.selectOne(new LambdaQueryWrapper<ClientSession>()
                .eq(ClientSession::getSessionId, sessionId));
        if (s == null || s.getKicked() != null && s.getKicked() == 1) return;
        s.setLastSeen(LocalDateTime.now());
        sessionMapper.updateById(s);
    }

    /**
     * 心跳滚动续期：从"当前到期时间"（已过期则从现在）再往后推 ttlSeconds。
     *
     * 这是修掉"会话 30 分钟硬死"的地方 —— touch() 只更新 last_seen，
     * 不续 expire_at，客户端只要活过 TTL 就必须重新登录。
     *
     * @return 续期后的会话；会话不存在返回 null
     */
    public ClientSession renew(Long sessionId, long ttlSeconds) {
        if (sessionId == null) return null;
        ClientSession s = sessionMapper.selectById(sessionId);
        if (s == null) return null;
        if (s.getKicked() != null && s.getKicked() == 1) return s;

        LocalDateTime now = LocalDateTime.now();
        // 心跳只把会话延长到“当前时间 + TTL”，不按旧到期时间累加，
        // 避免长期在线后 session 和租约到期时间无限向后滚。
        s.setExpireAt(now.plusSeconds(Math.max(1, ttlSeconds)));
        s.setLastSeen(now);
        sessionMapper.updateById(s);
        return s;
    }

    /** 该账号当前是否有在线会话（解绑的在线检查用） */
    public boolean hasOnlineSession(Long userId) {
        if (userId == null) return false;
        Long count = sessionMapper.selectCount(new LambdaQueryWrapper<ClientSession>()
                .eq(ClientSession::getUserId, userId)
                .eq(ClientSession::getKicked, 0)
                .gt(ClientSession::getExpireAt, LocalDateTime.now()));
        return count != null && count > 0;
    }

    /** 按 session_id 查会话 */
    public ClientSession findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return null;
        return sessionMapper.selectOne(new LambdaQueryWrapper<ClientSession>()
                .eq(ClientSession::getSessionId, sessionId));
    }

    /** 校验会话是否有效 */
    public boolean validate(String sessionId) {
        ClientSession s = sessionMapper.selectOne(new LambdaQueryWrapper<ClientSession>()
                .eq(ClientSession::getSessionId, sessionId));
        if (s == null) return false;
        if (s.getKicked() != null && s.getKicked() == 1) return false;
        return s.getExpireAt() != null && s.getExpireAt().isAfter(LocalDateTime.now());
    }

    /** 清理过期会话 */
    public int cleanup() {
        int n = sessionMapper.delete(new LambdaQueryWrapper<ClientSession>()
                .lt(ClientSession::getExpireAt, LocalDateTime.now().minusDays(1)));
        return n;
    }

    /** 清理指定时刻之前过期的会话（ClientCleanupTask 用，可配宽限期） */
    public int cleanupOlderThan(LocalDateTime cutoff) {
        return sessionMapper.delete(new LambdaQueryWrapper<ClientSession>()
                .lt(ClientSession::getExpireAt, cutoff));
    }

    // ══ 登录日志 ═══════════════════════════════════════════════════

    public Map<String, Object> loginLogs(int page, int pageSize, String keyword, String result) {
        LambdaQueryWrapper<ClientLoginLog> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(ClientLoginLog::getUsername, k)
                    .or().like(ClientLoginLog::getHwid, k)
                    .or().like(ClientLoginLog::getIp, k));
        }
        if (result != null && !result.isBlank() && !"all".equals(result)) {
            qw.eq(ClientLoginLog::getResult, result);
        }
        qw.orderByDesc(ClientLoginLog::getId);

        var p = loginLogMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);

        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientLoginLog l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("user_id", l.getUserId());
            m.put("username", l.getUsername());
            m.put("hwid", l.getHwid());
            m.put("ip", l.getIp());
            m.put("user_agent", l.getUserAgent());
            m.put("result", l.getResult());
            m.put("message", l.getMessage());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }

    /**
     * 写登录日志（客户端登录时调用）。
     *
     * 用 REQUIRES_NEW 独立事务：登录失败会抛异常回滚外层事务，
     * 但失败的登录记录必须留下，否则查不到爆破/黑名单拦截痕迹。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logLogin(Long userId, String username, String hwid, String ip,
                         String userAgent, boolean ok, String message) {
        try {
            ClientLoginLog l = new ClientLoginLog();
            l.setUserId(userId);
            l.setUsername(username);
            l.setHwid(hwid);
            l.setIp(ip);
            l.setUserAgent(userAgent != null && userAgent.length() > 250
                    ? userAgent.substring(0, 250) : userAgent);
            l.setResult(ok ? "ok" : "fail");
            l.setMessage(message);
            loginLogMapper.insert(l);
        } catch (Exception ignored) {
            // 日志失败不阻断业务
        }
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private String randomToken(int len) {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(chars.charAt(rnd.nextInt(chars.length())));
        return sb.toString();
    }
}
