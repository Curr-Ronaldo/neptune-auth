package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.ApiCodes;
import com.neptune.auth.common.ClientExitException;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.ClientAccessMapper;
import com.neptune.auth.common.LoginFrequencyLockedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端认证：注册 / 登录 / 心跳 / 卡密校验。
 *
 * 与卡密（RedeemService、ClientRechargeService）分工：
 * - 本服务管「账号」：注册、登录、会话、心跳
 * - RedeemService 管「卡密 ↔ 机器」：验证、硬件绑定（老模式）
 * - ClientRechargeService 管「卡密 ↔ 账号」：充值累加天数
 *
 * 有效期判定：账号维度 = max(client_user.expire_time, 名下/本机未过期卡的最大 expire_time)。
 * 两边都算，老卡（只绑了机器没充进账号）不至于升级后被判到期。
 */
@Service
public class ClientAuthService {

    private final ClientUserMapper userMapper;
    private final AgentCardMapper cardMapper;
    private final ClientSecurityService security;
    private final ClientCardLogService cardLog;
    private final ClientRechargeService rechargeService;
    private final ClientMetaService meta;
    private final ClientRateLimiter limiter;
    private final ClientDeviceService deviceService;
    private final ClientAccessMapper access;
    private final ClientAccessSettings accessSettings;
    private final ClientLoginGuardService loginGuard;
    private final ClientEnvGuardService envGuard;
    private final ApiSignService signService;
    private final ProfileLeaseService profileLease;
    private final com.neptune.auth.mapper.SystemSettingMapper settingMapper;
    private final com.neptune.auth.mapper.AgentCardTypeMapper cardTypeMapper;
    private final boolean trustEnabled;
    private final int trustMinScore;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 会话 TTL（秒）：每次心跳按这个值滚动续期 */
    private final long ttlSeconds;

    public ClientAuthService(ClientUserMapper userMapper,
                             AgentCardMapper cardMapper,
                             ClientSecurityService security,
                             ClientCardLogService cardLog,
                             ClientRechargeService rechargeService,
                             ClientMetaService meta,
                             ClientRateLimiter limiter,
                             ClientDeviceService deviceService,
                             ClientAccessMapper access,
                             ClientAccessSettings accessSettings,
                             ClientLoginGuardService loginGuard,
                             ClientEnvGuardService envGuard,
                             ApiSignService signService,
                             ProfileLeaseService profileLease,
                             com.neptune.auth.mapper.SystemSettingMapper settingMapper,
                             com.neptune.auth.mapper.AgentCardTypeMapper cardTypeMapper,
                             @Value("${neptune.auth.client-session-ttl-seconds:300}") long ttlSeconds,
                             @Value("${neptune.auth.trust.enabled:false}") boolean trustEnabled,
                             @Value("${neptune.auth.trust.min-score:60}") int trustMinScore) {
        this.userMapper = userMapper;
        this.cardMapper = cardMapper;
        this.security = security;
        this.cardLog = cardLog;
        this.rechargeService = rechargeService;
        this.meta = meta;
        this.limiter = limiter;
        this.deviceService = deviceService;
        this.access = access;
        this.accessSettings = accessSettings;
        this.loginGuard = loginGuard;
        this.envGuard = envGuard;
        this.signService = signService;
        this.profileLease = profileLease;
        this.settingMapper = settingMapper;
        this.cardTypeMapper = cardTypeMapper;
        this.ttlSeconds = Math.max(60, ttlSeconds);
        this.trustEnabled = trustEnabled;
        this.trustMinScore = trustMinScore;
    }

    // ══ 注册 ═══════════════════════════════════════════════════════

    @Transactional
    public Map<String, Object> register(String username, String password, String hwid, String card,
                                        String ip, String userAgent) {
        if (username == null || !username.trim().matches("[a-zA-Z0-9_]{6,32}")) {
            throw new BusinessException("用户名只能包含字母、数字、下划线，6-32 位");
        }
        if (password == null || password.length() < 6) {
            throw new BusinessException("密码至少 6 位");
        }
        String name = username.trim();
        String machine = normalizeHwid(hwid);

        limiter.hitLoginByIp(ip);

        // 注册不查黑名单：被封的账号可以直接开新号重新买卡
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, name));
        if (exists != null && exists > 0) {
            security.logLogin(null, name, hwid, ip, userAgent, false, "用户名已存在");
            throw new BusinessException("用户名已被占用");
        }

        ClientUser u = new ClientUser();
        u.setUsername(name);
        u.setPassword(encoder.encode(password));
        // 超级密码默认等于登录密码，用户改密后可自行区分
        u.setSuperPassword(encoder.encode(password));
        u.setMachineCode(machine);
        u.setStatus("active");
        u.setEnabled(1);
        u.setUnbindCount(0);
        u.setRegisterIp(ip);
        u.setDeleted(0);
        userMapper.insert(u);

        security.logLogin(u.getId(), name, hwid, ip, userAgent, true, "注册成功");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("user_id", u.getId());
        out.put("username", u.getUsername());
        out.put("machine_code", u.getMachineCode());

        // 注册赠送：管理端配置了「注册赠送卡密类型」就自动发一张对应的卡并直接激活
        if (card == null || card.isBlank()) {
            Long giftType = giftCardTypeId();
            if (giftType != null && giftType > 0) {
                giftRegisterCard(u, giftType, machine);
                out.put("gift_card_type", giftType);
                // 让客户端能提示"获赠多少天、到期时间"
                AgentCardType gift = cardTypeMapper.selectById(giftType);
                if (gift != null) {
                    int days = gift.getDurationDays() == null ? 0 : gift.getDurationDays();
                    int hours = gift.getDurationHours() == null ? 0 : gift.getDurationHours();
                    out.put("gift_days", days);
                    out.put("gift_hours", hours);
                    out.put("gift_total_hours", gift.totalHours());
                    out.put("gift_type_name", gift.getName());
                }
                out.put("gift_expire_at", u.getExpireTime());
                out.put("expire_at", u.getExpireTime());
            }
        }

        // 注册即充值：带卡密时顺便把天数充进账号
        if (card != null && !card.isBlank()) {
            Map<String, Object> recharge = rechargeService.recharge(u, card, machine, ip);
            out.put("expire_at", recharge.get("account_expire_after"));
            out.put("remain_days", recharge.get("remain_days"));
            out.put("recharged", true);
        }
        return out;
    }

    // ══ 注册赠送卡密 ══════════════════════════════════════════════

    /** 管理端配置的注册赠送卡密类型；未配置返回 null */
    private Long giftCardTypeId() {
        try {
            com.neptune.auth.domain.entity.SystemSetting row = settingMapper.selectOne(
                    new LambdaQueryWrapper<com.neptune.auth.domain.entity.SystemSetting>()
                            .eq(com.neptune.auth.domain.entity.SystemSetting::getKeyName,
                                "auth_register_gift_card_type"));
            if (row == null || row.getKeyValue() == null || row.getKeyValue().isBlank()) return null;
            long id = Long.parseLong(row.getKeyValue().trim());
            return id > 0 ? id : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 注册赠送：给新账号发一张指定类型的卡密并直接激活。
     * 发的是真卡密（能在卡密管理里看到），所以之后可以批量作废 / 扣时间 / 恢复。
     */
    private void giftRegisterCard(ClientUser u, Long typeId, String machine) {
        com.neptune.auth.domain.entity.AgentCardType type =
                cardTypeMapper.selectById(typeId);
        if (type == null || type.getEnabled() == null || type.getEnabled() != 1) return;
        LocalDateTime now = LocalDateTime.now();
        int days = type.getDurationDays() == null ? 0 : type.getDurationDays();
        int extraHours = type.getDurationHours() == null ? 0 : type.getDurationHours();
        int totalHours = type.totalHours();
        if (totalHours <= 0) totalHours = 24;
        LocalDateTime expire = now.plusHours(totalHours);

        com.neptune.auth.domain.entity.AgentCard c = new com.neptune.auth.domain.entity.AgentCard();
        c.setCardTypeId(typeId);
        c.setAgentId(1L);   // 归属作者端
        c.setUserId(u.getId());
        c.setCode(giftCode(type));
        c.setStatus("activated");
        c.setBatchId("REG-GIFT");
        c.setDurationDays(days);
        c.setDurationHours(extraHours);
        c.setUnitPrice(type.getUnitPrice());
        c.setPointsCost(java.math.BigDecimal.ZERO);
        c.setActivatedTime(now);
        c.setExpireTime(expire);
        c.setMachineCode(machine);
        c.setRedeemedCount(1);
        c.setLastRedeemTime(now);
        c.setDeleted(0);
        c.setCreateBy("register-gift");
        c.setUpdateBy("register-gift");
        cardMapper.insert(c);

        u.setExpireTime(expire);
        userMapper.updateById(u);

        String durationLabel = extraHours > 0 || days <= 0 ? totalHours + " 小时" : days + " 天";
        cardLog.log("gift", "client", c.getId(), c.getCode(), u.getId(), u.getUsername(),
                u.getRegisterIp(), machine, null, null,
                "注册赠送 " + durationLabel + "（类型 " + type.getName() + "）", true);
    }

    /** 赠送卡号：与正常生成的卡密同格式 —— <卡密类型前缀>-<32 位十六进制> */
    private String giftCode(com.neptune.auth.domain.entity.AgentCardType type) {
        String prefix = type == null || type.getPrefix() == null || type.getPrefix().isBlank()
                ? "GIFT" : type.getPrefix().trim();
        String hex = java.util.UUID.randomUUID().toString().replace("-", "");
        return prefix + "-" + hex.toUpperCase();
    }
    // ══ 登录 ═══════════════════════════════════════════════════════

    /**
     * 会话令牌：服务端 Ed25519 私钥签发，客户端本地验签后才放行（docs/94 P0-3）。
     * 未绑定设备密钥：v1 = "neptune-token-v1|session_id|HWID(大写)|expire_at(unix秒)|features"。
     * 已绑定设备密钥：v2 在末尾追加 |device_pubkey（base64），换机/换密钥验签失败。
     * 令牌有效期与会话 TTL 一致，每次心跳滚动续期时重新签发。
     */
    private void putSessionToken(Map<String, Object> out, String sessionId, String hwid,
                                 long ttlSeconds, String devicePubkey) {
        long expireAt = System.currentTimeMillis() / 1000L + Math.max(60L, ttlSeconds);
        String payload;
        if (devicePubkey != null && !devicePubkey.isBlank()) {
            payload = "neptune-token-v2|" + sessionId + "|" + hwid + "|" + expireAt + "|all|" + devicePubkey;
        } else {
            payload = "neptune-token-v1|" + sessionId + "|" + hwid + "|" + expireAt + "|all";
        }
        String token = signService.signToken(payload);
        if (token != null) {
            out.put("session_token", token);
            out.put("token_expire_at", expireAt);
            out.put("token_features", "all");
            out.put("token_version", devicePubkey != null && !devicePubkey.isBlank() ? 2 : 1);
        }
    }

    public Map<String, Object> login(String username, String password, String hwid,
                                     String ip, String userAgent,
                                     Map<String, String> components) {
        return login(username, password, hwid, ip, userAgent, components, false, null);
    }

    public Map<String, Object> login(String username, String password, String hwid,
                                     String ip, String userAgent,
                                     Map<String, String> components, boolean profileLeaseRequested) {
        return login(username, password, hwid, ip, userAgent, components, profileLeaseRequested, null);
    }

    /** 校验设备公钥（base64 32 字节裸 Ed25519 公钥）；格式不对返回 null。 */
    private static String cleanDevicePubkey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try {
            byte[] b = java.util.Base64.getDecoder().decode(s);
            if (b.length != 32) return null;
        } catch (Exception e) {
            return null;
        }
        return s;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
            noRollbackFor = LoginFrequencyLockedException.class)
    public Map<String, Object> login(String username, String password, String hwid,
                                     String ip, String userAgent,
                                     Map<String, String> components, boolean profileLeaseRequested,
                                     String devicePubkeyRaw) {
        if (profileLeaseRequested) profileLease.requireAvailable();
        String devicePubkey = cleanDevicePubkey(devicePubkeyRaw);
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("请输入用户名和密码");
        }
        String name = username.trim();

        limiter.hitLoginByIp(ip);
        limiter.hitLoginByUser(name);

        ClientUser u = userMapper.selectOne(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, name));

        if (u == null || !matches(password, u.getPassword())) {
            security.logLogin(null, name, hwid, ip, userAgent, false, "账号或密码错误");
            cardLog.log("login", "client", null, null, u == null ? null : u.getId(), name,
                    ip, hwid, null, null, "账号或密码错误", false);
            throw new BusinessException("账号或密码错误", 401);
        }

        access.lockUser(u.getId());
        u = userMapper.selectById(u.getId());
        loginGuard.requireUnlocked(u.getId());

        if (u.getEnabled() == null || u.getEnabled() != 1 || "banned".equals(u.getStatus())) {
            String reason = u.getBanReason() == null || u.getBanReason().isBlank()
                    ? "账号已被封停" : u.getBanReason();
            security.logLogin(u.getId(), name, hwid, ip, userAgent, false, reason);
            cardLog.log("login", "client", null, null, u.getId(), name,
                    ip, hwid, null, null, reason, false);
            throw new ApiCodeException(ApiCodes.BANNED, reason, 403);
        }

        // 账号级黑名单（唯一生效的判定维度）
        String userBan = security.checkBanned(u.getId());
        if (userBan != null) {
            security.logLogin(u.getId(), name, hwid, ip, userAgent, false, userBan);
            throw new ApiCodeException(ApiCodes.BANNED, userBan, 403);
        }

        // 首次登录绑定设备指纹；已绑定时按三条规则处理
        String machine = normalizeHwid(hwid);
        String boundHwid = u.getMachineCode();
        ClientDeviceService.MatchResult deviceMatch = deviceService.match(u.getId(), machine, components);
        // 上次登录 IP：没有登录记录时退回注册 IP（否则刚注册就换机必被拦）
        String lastIp = u.getLastLoginIp() != null && !u.getLastLoginIp().isBlank()
                ? u.getLastLoginIp() : u.getRegisterIp();
        boolean sameNetwork = deviceService.sameNetwork(ip, lastIp);
        boolean autoRebind = false;

        if (boundHwid == null || boundHwid.isBlank()) {
            u.setMachineCode(machine);
        } else if (!machine.isEmpty() && !boundHwid.equalsIgnoreCase(machine)) {
            // 规则一：同一网络换机 / 重装系统 → 自动免费重绑（原版行为，用户无感）
            if (deviceService.isSameIpRebind() && sameNetwork) {
                u.setMachineCode(machine);
                cardLog.log("device", "client", null, null, u.getId(), u.getUsername(),
                        ip, machine, null, null, "同网络换机自动重绑 ip=" + ip, true);
                deviceService.raiseDeviceRisk(u.getId(), "device_rebind_same_ip",
                        "同网络自动重绑 旧=" + boundHwid + " 新=" + machine + " ip=" + ip);
                autoRebind = true;
            } else if (deviceService.isEnforce() && "fuzzy".equals(deviceMatch.verdict())) {
                // 规则二（宽松模式）：5 项命中达阈值 → 换硬件放行
                u.setMachineCode(machine);
                cardLog.log("device", "client", null, null, u.getId(), u.getUsername(),
                        ip, machine, null, null, "硬件变更放行 hits=" + deviceMatch.hits(), true);
                deviceService.raiseDeviceRisk(u.getId(), "device_fuzzy",
                        "硬件变更放行 hits=" + deviceMatch.hits() + " 旧=" + boundHwid + " 新=" + machine);
            } else {
                // 规则三：IP 也变了 → 需要解绑（自助扣时长 / 找代理免费）
                security.logLogin(u.getId(), name, hwid, ip, userAgent, false, "设备变更且网络变化");
                cardLog.log("login", "client", null, null, u.getId(), name,
                        ip, machine, null, null, "设备变更且网络变化，需解绑", false);
                deviceService.raiseDeviceRisk(u.getId(), "device_mismatch",
                        "指纹不符 bound=" + boundHwid + " incoming=" + machine
                                + " hits=" + deviceMatch.hits() + " lastIp=" + lastIp + " ip=" + ip);
                throw new ApiCodeException(ApiCodes.UNBIND_REQUIRED,
                        "设备已变更：同一网络下可直接登录；网络也变了需先解绑（自助解绑扣授权时长，联系代理免费）",
                        403);
            }
        }
        deviceService.record(u.getId(), machine, components, ip);

        u.setLastLoginTime(LocalDateTime.now());
        u.setLastLoginIp(ip);
        userMapper.updateById(u);

        // 没有时长不允许登录：注册后必须先用卡密充值
        LocalDateTime gateExpire = effectiveExpire(u);
        if (gateExpire == null || gateExpire.isBefore(LocalDateTime.now())) {
            security.logLogin(u.getId(), name, hwid, ip, userAgent, false, "账号未充值或已到期");
            cardLog.log("login", "client", null, null, u.getId(), u.getUsername(),
                    ip, machine, null, null, "账号未充值或已到期，拒绝登录", false);
            throw new ApiCodeException(ApiCodes.EXPIRED, "账号未充值或已到期，请先充值卡密后再登录", 403);
        }

        if (loginGuard.recordLogin(u)) {
            throw new LoginFrequencyLockedException(ClientLoginGuardService.REASON);
        }

        // 建会话
        ClientSession session = security.createSession(
                u.getId(), u.getUsername(), machine, ip, userAgent, null, meta.sessionTtlSeconds(),
                devicePubkey);

        security.logLogin(u.getId(), name, hwid, ip, userAgent, true, "登录成功");
        cardLog.log("login", "client", null, null, u.getId(), u.getUsername(),
                ip, machine, null, null, "登录成功", true);

        LocalDateTime accountExpire = effectiveExpire(u);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("session_id", session.getSessionId());
        out.put("expire_at", session.getExpireAt());
        out.put("ttl_seconds", meta.sessionTtlSeconds());
        out.put("heartbeat_interval_ms", meta.heartbeatIntervalMs());
        // 会话令牌：客户端本地验签后才放行（服务端 Ed25519 私钥签名）
        putSessionToken(out, session.getSessionId(), session.getHwid(), meta.sessionTtlSeconds(),
                session.getDevicePubkey());
        if (profileLeaseRequested) profileLease.issue(out, session, accountExpire);

        Map<String, Object> account = new LinkedHashMap<>();
        account.put("id", u.getId());
        account.put("username", u.getUsername());
        account.put("machine_code", u.getMachineCode());
        account.put("expire_at", accountExpire);
        account.put("remain_seconds", remainSeconds(accountExpire));
        out.put("account", account);

        // 兼容老客户端字段
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", u.getId());
        user.put("username", u.getUsername());
        user.put("machine_code", u.getMachineCode());
        out.put("user", user);

        out.put("cards", listActiveCards(u));
        if (autoRebind) {
            out.put("rebind", "auto_same_ip");
        }

        // 信任分（客户端分散校验上报）：未启用时不出现在响应里，老客户端无感
        if (trustEnabled) {
            out.put("trust_require", Map.of(
                    "min_score", trustMinScore,
                    "items", List.of("resp_sig", "pin", "code_hash")));
            out.put("trust_state", Map.of(
                    "score", 0,
                    "missing", List.of("resp_sig", "pin", "code_hash")));
            out.put("features", Map.of("aimbot", false, "esp", false, "map", true));
        }
        return out;
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Map<String, Object> trial(String username, String password, String hwid,
                                     String ip, Map<String, String> components) {
        if (!accessSettings.trialEnabled()) throw new ApiCodeException("trial_disabled", "试用功能未启用", 403);
        String machine = normalizeHwid(hwid);
        if (machine.isEmpty() || machine.length() > 128) throw new BusinessException("hwid 长度必须为 1-128");
        ClientUser authenticated = authenticate(username, password, machine, ip);
        access.lockUser(authenticated.getId());
        ClientUser u = userMapper.selectById(authenticated.getId());
        loginGuard.requireUnlocked(u.getId());
        if (u.getMachineCode() != null && !u.getMachineCode().isBlank()
                && !machine.equals(normalizeHwid(u.getMachineCode()))) {
            throw new ApiCodeException(ApiCodes.UNBIND_REQUIRED, "请先完成设备解绑后领取试用", 403);
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime existing = access.trialExpireForUser(u.getId());
        if (existing == null) {
            access.grantTrial(machine, u.getId(), now.plusMinutes(accessSettings.trialMinutes()), now);
        }
        Long owner = access.lockTrialOwner(machine);
        if (!u.getId().equals(owner)) throw new ApiCodeException("trial_already_claimed", "该设备已领取过试用", 409);
        LocalDateTime expire = access.trialExpireForUser(u.getId());
        if (expire == null) throw new ApiCodeException("trial_already_claimed", "该账号已领取过试用", 409);
        if (u.getMachineCode() == null || u.getMachineCode().isBlank()) {
            u.setMachineCode(machine);
            userMapper.updateById(u);
        }
        deviceService.record(u.getId(), machine, components, ip);
        return Map.of("ok", true, "trial_expire_at", expire,
                "remain_seconds", remainSeconds(expire), "next_action", "login");
    }

    // ══ 账号密码校验（不带会话副作用，充值/查询用）════════════════════

    /**
     * 只校验账号密码 + 封停状态，不建会话、不绑设备。
     *
     * 给"账号 + 卡密充值"这种调用用：它不该因为充值顺手把用户登上线。
     */
    public ClientUser authenticate(String username, String password, String hwid, String ip) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("请输入账号和密码");
        }
        String name = username.trim();
        limiter.hitLoginByIp(ip);
        limiter.hitLoginByUser(name);

        ClientUser u = userMapper.selectOne(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, name));
        if (u == null || !matches(password, u.getPassword())) {
            cardLog.log("auth", "client", null, null, u == null ? null : u.getId(), name,
                    ip, hwid, null, null, "账号或密码错误", false);
            throw new BusinessException("账号或密码错误", 401);
        }
        if (u.getEnabled() == null || u.getEnabled() != 1 || "banned".equals(u.getStatus())) {
            String reason = u.getBanReason() == null || u.getBanReason().isBlank()
                    ? "账号已被封停" : u.getBanReason();
            throw new BusinessException(reason, 403);
        }
        loginGuard.requireUnlocked(u.getId());
        String banReason = security.checkBanned(u.getId());
        if (banReason != null) {
            throw new BusinessException(banReason, 403);
        }
        return u;
    }

    /** 按 ID 取账号（会话已校验时用） */
    public ClientUser userById(Long userId) {
        ClientUser u = userId == null ? null : userMapper.selectById(userId);
        if (u == null) {
            throw new BusinessException("账号不存在", 401);
        }
        return u;
    }

    // ══ 心跳 ═══════════════════════════════════════════════════════

    /**
     * 心跳：滚动续期 + 到期判定。
     *
     * 到期/被封/被踢一律抛 {@link ClientExitException}，客户端据此直接退出进程，
     * 而不是停在登录界面反复重试。
     */
    public Map<String, Object> heartbeat(String sessionId, String hwid, String ip) {
        return heartbeat(sessionId, hwid, ip, null);
    }

    public Map<String, Object> heartbeat(String sessionId, String hwid, String ip, String clientVersion) {
        return heartbeat(sessionId, hwid, ip, clientVersion, false);
    }

    public Map<String, Object> heartbeat(String sessionId, String hwid, String ip,
                                         String clientVersion, boolean profileLeaseRequested) {
        if (profileLeaseRequested) profileLease.requireAvailable();
        if (sessionId == null || sessionId.isBlank()) {
            throw new BusinessException("缺少 session_id");
        }
        ClientSession s = findSession(sessionId);
        if (s == null) {
            throw new BusinessException("会话不存在，请重新登录", 401);
        }
        if (s.getKicked() != null && s.getKicked() == 1) {
            throw new ClientExitException(
                    s.getKickReason() == null || s.getKickReason().isBlank()
                            ? "已被踢下线" : s.getKickReason(), "kicked");
        }
        if (s.getExpireAt() == null || s.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException("会话已过期，请重新登录", 401);
        }

        String machine = normalizeHwid(hwid);
        // 设备指纹变化 → 直接拒绝（带 code，客户端据此走解绑流程）
        if (!machine.isEmpty()
                && s.getHwid() != null && !s.getHwid().isBlank()
                && !s.getHwid().equalsIgnoreCase(machine)) {
            throw new ApiCodeException(ApiCodes.DEVICE_MISMATCH, "设备指纹与会话不一致", 403);
        }

        ClientUser u = userMapper.selectById(s.getUserId());
        if (u == null) {
            throw new ClientExitException("账号不存在", "gone");
        }
        if (u.getEnabled() == null || u.getEnabled() != 1 || "banned".equals(u.getStatus())) {
            String reason = u.getBanReason() == null || u.getBanReason().isBlank()
                    ? "账号已被封停" : u.getBanReason();
            security.kickUser(u.getId(), reason);
            throw new ClientExitException(reason, "banned", 403);
        }
        try { loginGuard.requireUnlocked(u.getId()); }
        catch (ApiCodeException locked) {
            security.kickUser(u.getId(), locked.getMessage());
            throw new ClientExitException(locked.getMessage(), "kicked", 403);
        }
        String banReason = security.checkBanned(u.getId());
        if (banReason != null) {
            security.kickUser(u.getId(), banReason);
            throw new ClientExitException(banReason, "banned", 403);
        }
        // 环境检测缺报检查（只对带 env 能力的新版本做；命中即封/只记风控由后台开关决定）
        if (envGuard != null) envGuard.checkHeartbeat(s, u, clientVersion, meta.heartbeatIntervalMs());

        LocalDateTime accountExpire = effectiveExpire(u);
        if (accountExpire == null || accountExpire.isBefore(LocalDateTime.now())) {
            security.kickUser(u.getId(), "账号已到期");
            throw new ClientExitException("账号已到期，请充值后再登录", "expired");
        }

        ClientSession renewed = security.renew(s.getId(), meta.sessionTtlSeconds());

        u.setLastHeartbeat(LocalDateTime.now());
        u.setLastHeartbeatIp(ip);
        userMapper.updateById(u);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("session_expire_at", renewed == null ? null : renewed.getExpireAt());
        out.put("account_expire_at", accountExpire);
        out.put("remain_seconds", remainSeconds(accountExpire));
        out.put("remain_days", Math.max(0, Duration.between(LocalDateTime.now(), accountExpire).toDays()));
        out.put("heartbeat_interval_ms", meta.heartbeatIntervalMs());
        out.put("ttl_seconds", meta.sessionTtlSeconds());
        out.put("force_exit", false);
        // 每次心跳滚动续期时重新签发会话令牌（客户端验签失败即退出登录流程）
        putSessionToken(out, s.getSessionId(), s.getHwid(), meta.sessionTtlSeconds(),
                s.getDevicePubkey());
        if (profileLeaseRequested) profileLease.issue(out, renewed, accountExpire);

        // 兼容老客户端字段
        out.put("expire_at", renewed == null ? null : renewed.getExpireAt());
        out.put("remain_minutes", remainSeconds(accountExpire) / 60);
        return out;
    }

    // ══ 卡密校验（带会话）═════════════════════════════════════════

    /** 校验会话 + 黑名单，通过返回会话；不通过抛异常 */
    public ClientSession requireSession(String sessionId, String hwid, String ip) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new BusinessException("缺少 session_id，请先登录", 401);
        }
        ClientSession s = findSession(sessionId);
        if (s == null) throw new BusinessException("会话不存在，请重新登录", 401);
        if (s.getKicked() != null && s.getKicked() == 1) {
            throw new ClientExitException(
                    s.getKickReason() == null || s.getKickReason().isBlank()
                            ? "已被踢下线" : s.getKickReason(), "kicked");
        }
        if (s.getExpireAt() == null || s.getExpireAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException("会话已过期，请重新登录", 401);
        }
        loginGuard.requireUnlocked(s.getUserId());
        String banReason = security.checkBanned(s.getUserId());
        if (banReason != null) {
            throw new BusinessException(banReason, 403);
        }
        security.touch(sessionId);
        return s;
    }

    // ══ 退出 ═══════════════════════════════════════════════════════

    public Map<String, Object> logout(String sessionId, String reason) {
        if (sessionId == null || sessionId.isBlank()) {
            return Map.of("ok", true);
        }
        ClientSession s = findSession(sessionId);
        if (s != null) {
            s.setKicked(1);
            s.setKickReason(reason == null || reason.isBlank() ? "主动退出" : reason);
            security.kick(s.getId(), s.getKickReason());
            // 主动退出 → 立刻离线（否则管理端还要显示在线最多 90 秒）
            security.markOffline(s.getUserId());
            cardLog.log("logout", "client", null, null, s.getUserId(), s.getUsername(),
                    s.getIp(), s.getHwid(), null, null, s.getKickReason(), true);
        }
        return Map.of("ok", true);
    }

    // ══ 改密 ═══════════════════════════════════════════════════════

    /**
     * 改密。
     *
     * 优先用超级密码校验（客户端"改密"页那一栏填的是超级密码，对齐 QPLib 的
     * QPUserSetPass(user, super_pass, new_pass)）；superPassword 为空时退回旧密码。
     */
    @Transactional
    public Map<String, Object> changePassword(String username, String oldPwd, String superPwd,
                                              String newPwd) {
        if (username == null || username.isBlank()) throw new BusinessException("缺少用户名");
        if (newPwd == null || newPwd.length() < 6) throw new BusinessException("新密码至少 6 位");

        ClientUser u = userMapper.selectOne(new LambdaQueryWrapper<ClientUser>()
                .eq(ClientUser::getUsername, username.trim()));
        if (u == null) throw new BusinessException("账号不存在", 404);

        boolean bySuper = superPwd != null && !superPwd.isBlank();
        String expected = bySuper ? u.getSuperPassword() : u.getPassword();
        boolean verified;
        if (bySuper && (expected == null || expected.isBlank())) {
            // 老账号没有超级密码列的历史值：退回登录密码
            expected = u.getPassword();
        }
        verified = matches(bySuper ? superPwd : oldPwd, expected);
        if (!verified) {
            throw new BusinessException(bySuper ? "超级密码不正确" : "旧密码不正确", 401);
        }

        u.setPassword(encoder.encode(newPwd));
        userMapper.updateById(u);

        // 改密后踢掉所有会话
        security.kickUser(u.getId(), "修改密码，需重新登录");
        cardLog.log("password", "client", null, null, u.getId(), u.getUsername(),
                null, null, null, null, "修改密码", true);
        return Map.of("ok", true);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    /** 账号当前有效到期时间：账号字段、名下卡、本机绑定的卡三者取最大 */
    private LocalDateTime effectiveExpire(ClientUser u) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime exp = later(u.getExpireTime(), access.trialExpireForUser(u.getId()));

        List<AgentCard> byUser = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getUserId, u.getId())
                .eq(AgentCard::getStatus, "activated")
                .gt(AgentCard::getExpireTime, now));
        for (AgentCard c : byUser) {
            exp = later(exp, c.getExpireTime());
        }

        // 机器码维度只认「本账号的卡」或「无主卡（老式卡密↔机器模式）」。
        // 早期这里只按 machine_code 匹配，导致同一台机器上新注册的账号会白捡
        // 别人账号在这台机器上激活的卡剩余时长（表现为"没开注册赠送却有时长"）。
        String machine = u.getMachineCode();
        if (machine != null && !machine.isBlank()) {
            List<AgentCard> byMachine = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                    .eq(AgentCard::getMachineCode, machine)
                    .eq(AgentCard::getStatus, "activated")
                    .gt(AgentCard::getExpireTime, now)
                    .and(w -> w.eq(AgentCard::getUserId, u.getId()).or().isNull(AgentCard::getUserId)));
            for (AgentCard c : byMachine) {
                exp = later(exp, c.getExpireTime());
            }
        }
        return exp;
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return b.isAfter(a) ? b : a;
    }

    private static long remainSeconds(LocalDateTime expireAt) {
        if (expireAt == null) return 0;
        long s = Duration.between(LocalDateTime.now(), expireAt).getSeconds();
        return Math.max(0, s);
    }

    /** 机器码归一化：去空格、统一大写（老库里存的可能大小写混杂） */
    static String normalizeHwid(String hwid) {
        return hwid == null ? "" : hwid.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private ClientSession findSession(String sessionId) {
        return security.findBySessionId(sessionId);
    }

    private boolean matches(String raw, String hash) {
        if (raw == null || hash == null) return false;
        try {
            return encoder.matches(raw, hash);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 该账号名下有效的卡（按账号归属 + 本机机器码） */
    private List<Map<String, Object>> listActiveCards(ClientUser u) {
        List<Map<String, Object>> out = new ArrayList<>();
        String machineCode = u.getMachineCode();

        LocalDateTime now = LocalDateTime.now();
        List<AgentCard> cards = cardMapper.selectList(new LambdaQueryWrapper<AgentCard>()
                .eq(AgentCard::getStatus, "activated")
                .gt(AgentCard::getExpireTime, now)
                .and(w -> {
                    w.eq(AgentCard::getUserId, u.getId());
                    if (machineCode != null && !machineCode.isBlank()) {
                        w.or().eq(AgentCard::getMachineCode, machineCode);
                    }
                })
                .orderByDesc(AgentCard::getExpireTime));

        for (AgentCard c : cards) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", c.getCode());
            m.put("expire_time", c.getExpireTime());
            m.put("duration_days", c.getDurationDays());
            m.put("duration_hours", c.getDurationHours());
            m.put("total_hours", c.totalHours());
            long mins = Duration.between(now, c.getExpireTime()).toMinutes();
            m.put("remain_minutes", Math.max(0, mins));
            m.put("remain_hours", java.math.BigDecimal.valueOf(Math.max(0, mins))
                    .divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP));
            out.add(m);
        }
        return out;
    }
}
