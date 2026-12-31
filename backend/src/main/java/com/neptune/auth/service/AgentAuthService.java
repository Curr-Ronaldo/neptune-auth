package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.common.PasswordPolicy;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 代理商认证：登录 / me / 改密。
 *
 * <p>登录流程：账号锁定检查 → 密码校验（失败计数，达阈值锁定账号）→ 2FA（已绑定则返回
 * challenge；未绑定且策略强制则要求先绑定）→ 签发 JWT。</p>
 */
@Service
public class AgentAuthService {

    private final AgentMapper agentMapper;
    private final TokenService tokenService;
    private final com.neptune.auth.service.AgentPermissionService permService;
    private final LogService logService;
    private final AgentLoginGuardService loginGuard;
    private final AgentLoginLockService lockService;
    private final SecuritySettings securitySettings;
    private final TwoFactorService twoFactor;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AgentAuthService(AgentMapper agentMapper, TokenService tokenService, LogService logService,
                            com.neptune.auth.service.AgentPermissionService permService,
                            AgentLoginGuardService loginGuard,
                            AgentLoginLockService lockService,
                            SecuritySettings securitySettings,
                            TwoFactorService twoFactor) {
        this.agentMapper = agentMapper;
        this.tokenService = tokenService;
        this.logService = logService;
        this.permService = permService;
        this.loginGuard = loginGuard;
        this.lockService = lockService;
        this.securitySettings = securitySettings;
        this.twoFactor = twoFactor;
    }

    /** 登录（第一步）：校验账号密码；需要 2FA 时不签发正式令牌 */
    public Map<String, Object> login(String username, String password, String clientIp) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("账号和密码不能为空");
        }
        Agent agent = agentMapper.selectOne(
                new LambdaQueryWrapper<Agent>().eq(Agent::getUsername, username.trim()));
        if (agent != null) {
            if (loginGuard.isFrozen(agent.getId())) {
                logService.write("agent", "login", "warn",
                        "账号因密码错误次数过多而冻结：" + username, "agent:" + username, clientIp);
                throw new BusinessException("代理账号已冻结，请联系上级代理解除", 423);
            }
            long locked = lockService.lockedSeconds("agent", agent.getId());
            if (locked > 0) {
                logService.write("agent", "login", "warn",
                        "账号处于登录锁定期：" + username, "agent:" + username, clientIp);
                throw lockService.lockedException(locked);
            }
        }
        if (agent == null || !encoder.matches(password, agent.getPassword())) {
            boolean frozen = agent != null && loginGuard.recordFailure(agent.getId());
            if (agent != null) {
                boolean locked = lockService.recordFailure("agent", agent.getId(),
                        securitySettings.agentMaxFail(),
                        securitySettings.agentWindowSeconds(),
                        securitySettings.agentLockMinutes());
                logService.write("agent", "login", "warn",
                        "登录失败：" + username + (locked ? "（已达阈值，账号锁定）" : ""),
                        "agent:" + username, clientIp);
                if (locked) {
                    throw new BusinessException("登录失败次数过多，账号已临时锁定，请稍后再试", 423);
                }
            } else {
                logService.write("agent", "login", "warn",
                        "登录失败：" + username, "agent:" + username, clientIp);
            }
            if (frozen) {
                throw new BusinessException("代理账号已冻结，请联系上级代理解除", 423);
            }
            throw new BusinessException("用户名或密码错误", 401);
        }
        if (agent.getEnabled() == null || agent.getEnabled() != 1) {
            throw new BusinessException("账号已停用", 403);
        }

        // 密码正确：清失败计数
        lockService.recordSuccess("agent", agent.getId());

        // 2FA 判定
        boolean enabled2fa = twoFactor.isEnabled("agent", agent.getId());
        boolean required2fa = securitySettings.agent2faRequired();
        if (enabled2fa) {
            String challengeId = twoFactor.startChallenge("agent", agent.getId(), agent.getUsername());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("need_2fa", true);
            out.put("challenge_id", challengeId);
            out.put("expires_in", 300);
            return out;
        }
        if (required2fa) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("need_2fa_setup", true);
            out.put("setup_token", twoFactor.beginSetup("agent", agent.getId(), agent.getUsername())
                    .get("setup_token"));
            return out;
        }

        return issueFor(agent, clientIp);
    }

    /** 登录第二步：校验 2FA 码 / 恢复码后签发正式令牌 */
    public Map<String, Object> login2fa(String challengeId, String code, String recoveryCode, String clientIp) {
        TwoFactorService.Challenge c = twoFactor.verifyChallenge(challengeId, code, recoveryCode);
        if (c == null || !"agent".equals(c.accountType)) {
            throw new BusinessException("验证码错误或已过期", 401);
        }
        Agent agent = agentMapper.selectById(c.accountId);
        if (agent == null) throw new BusinessException("账号不存在", 404);
        if (agent.getEnabled() == null || agent.getEnabled() != 1) {
            throw new BusinessException("账号已停用", 403);
        }
        lockService.recordSuccess("agent", agent.getId());
        Map<String, Object> out = issueFor(agent, clientIp);
        out.put("need_2fa", false);
        return out;
    }

    /** 完成登录：更新登录时间/地址并签发令牌 */
    private Map<String, Object> issueFor(Agent agent, String clientIp) {
        agent.setLastLoginTime(LocalDateTime.now());
        agent.setLastLoginIp(clientIp);
        agentMapper.updateById(agent);

        String token = tokenService.issue(agent.getId(), agent.getUsername());
        logService.write("agent", "login", "info",
                "代理商登录成功", "agent:" + agent.getUsername(), clientIp);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("token", token);
        out.put("expires_in", tokenService.getExpireSeconds());
        out.put("must_change_password", agent.getMustChangePwd() != null && agent.getMustChangePwd() == 1);
        return out;
    }

    /** 当前代理商信息 */
    public Map<String, Object> me(Long agentId) {
        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) {
            throw new BusinessException("代理商不存在", 404);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", agent.getId());
        out.put("username", agent.getUsername());
        out.put("balance", agent.getBalance());
        out.put("discount", agent.getDiscount());
        out.put("unit_price", agent.getUnitPrice());
        // 实际提卡单价：总代理 = 单价 × 折扣，下级 = 自己单价
        out.put("agent_unit_price", CardService.billingUnitPrice(agent));
        out.put("enabled", agent.getEnabled());
        out.put("max_batch", agent.getMaxBatch());
        out.put("can_create_type", agent.getCanCreateType());
        out.put("must_change_password", agent.getMustChangePwd() != null && agent.getMustChangePwd() == 1);
        out.put("last_login_time", agent.getLastLoginTime());
        // 代理端据此隐藏无权限的菜单与按钮；服务端接口同样会校验（双保险）
        out.put("parent_id", agent.getParentId());
        out.put("is_root", agent.getParentId() == null);
        out.put("perms", permService.granted(agentId));
        out.put("perms_default", permService.isDefault(agentId));
        out.put("created_at", agent.getCreateTime());
        out.put("two_factor_enabled", twoFactor.isEnabled("agent", agentId));
        return out;
    }

    /** 发起 2FA 绑定（登录状态下），返回 secret 与 otpauth URI */
    public Map<String, Object> begin2fa(Long agentId, String username) {
        return twoFactor.beginSetup("agent", agentId, username);
    }

    /** 提交 6 位码完成绑定，返回恢复码（只显示一次） */
    public Map<String, Object> confirm2fa(String setupToken, String code) {
        return twoFactor.confirmSetup(setupToken, code);
    }

    /** 关闭 2FA（需当前 TOTP 校验） */
    public boolean disable2fa(Long agentId, String code) {
        return twoFactor.disable("agent", agentId, code);
    }

    /** 修改密码 */
    public void changePassword(Long agentId, String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.isBlank()) {
            throw new BusinessException("新密码不能为空");
        }
        Agent agent = agentMapper.selectById(agentId);
        if (agent == null) {
            throw new BusinessException("代理商不存在", 404);
        }
        if (!encoder.matches(oldPassword == null ? "" : oldPassword, agent.getPassword())) {
            throw new BusinessException("原密码错误");
        }
        String weak = PasswordPolicy.validate(newPassword, agent.getUsername());
        if (weak != null) {
            throw new BusinessException(weak);
        }
        if (encoder.matches(newPassword, agent.getPassword())) {
            throw new BusinessException("新密码需与当前密码不同");
        }
        agent.setPassword(encoder.encode(newPassword));
        agent.setMustChangePwd(0);
        agent.setUpdateBy("agent:" + agent.getUsername());
        agentMapper.updateById(agent);

        logService.write("agent", "change-password", "info",
                "代理商修改密码", "agent:" + agent.getUsername(), "");
    }
}
