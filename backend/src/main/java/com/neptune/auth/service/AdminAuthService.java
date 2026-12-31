package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.common.PasswordPolicy;
import com.neptune.auth.domain.entity.Admin;
import com.neptune.auth.mapper.AdminMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理员认证（含 2FA 两步登录）。
 */
@Service
public class AdminAuthService {

    private final AdminMapper mapper;
    private final AdminTokenService tokenService;
    private final AgentLoginLockService lockService;
    private final SecuritySettings securitySettings;
    private final TwoFactorService twoFactor;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminAuthService(AdminMapper mapper, AdminTokenService tokenService,
                            AgentLoginLockService lockService, SecuritySettings securitySettings,
                            TwoFactorService twoFactor) {
        this.mapper = mapper;
        this.tokenService = tokenService;
        this.lockService = lockService;
        this.securitySettings = securitySettings;
        this.twoFactor = twoFactor;
    }

    /** 登录（第一步）：校验密码；需要 2FA 时不签发正式令牌 */
    public Map<String, Object> login(String username, String password, String clientIp) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("请输入账号和密码");
        }
        Admin a = mapper.selectOne(new LambdaQueryWrapper<Admin>()
                .eq(Admin::getUsername, username.trim()));
        if (a != null) {
            long locked = lockService.lockedSeconds("admin", a.getId());
            if (locked > 0) {
                throw lockService.lockedException(locked);
            }
        }
        if (a == null || !encoder.matches(password, a.getPassword())) {
            if (a != null) {
                boolean locked = lockService.recordFailure("admin", a.getId(),
                        securitySettings.agentMaxFail(),
                        securitySettings.agentWindowSeconds(),
                        securitySettings.agentLockMinutes());
                if (locked) {
                    throw new BusinessException("登录失败次数过多，账号已临时锁定，请稍后再试", 423);
                }
            }
            throw new BusinessException("账号或密码错误", 401);
        }
        if (a.getEnabled() == null || a.getEnabled() != 1) {
            throw new BusinessException("该管理员账号已被停用", 403);
        }

        lockService.recordSuccess("admin", a.getId());

        boolean enabled2fa = twoFactor.isEnabled("admin", a.getId());
        boolean required2fa = securitySettings.admin2faRequired();
        if (enabled2fa) {
            String challengeId = twoFactor.startChallenge("admin", a.getId(), a.getUsername());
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
            out.put("setup_token", twoFactor.beginSetup("admin", a.getId(), a.getUsername())
                    .get("setup_token"));
            return out;
        }
        return issueFor(a, clientIp);
    }

    /** 登录第二步：校验 2FA 后签发管理员令牌 */
    public Map<String, Object> login2fa(String challengeId, String code, String recoveryCode, String clientIp) {
        TwoFactorService.Challenge c = twoFactor.verifyChallenge(challengeId, code, recoveryCode);
        if (c == null || !"admin".equals(c.accountType)) {
            throw new BusinessException("验证码错误或已过期", 401);
        }
        Admin a = mapper.selectById(c.accountId);
        if (a == null) throw new BusinessException("管理员不存在", 404);
        if (a.getEnabled() == null || a.getEnabled() != 1) {
            throw new BusinessException("该管理员账号已被停用", 403);
        }
        lockService.recordSuccess("admin", a.getId());
        Map<String, Object> out = issueFor(a, clientIp);
        out.put("need_2fa", false);
        return out;
    }

    private Map<String, Object> issueFor(Admin a, String clientIp) {
        a.setLastLoginTime(LocalDateTime.now());
        a.setLastLoginIp(clientIp);
        mapper.updateById(a);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("token", tokenService.issue(a.getId(), a.getUsername(), a.getRole()));
        out.put("expires_in", tokenService.getExpireSeconds());
        out.put("admin", toMap(a));
        return out;
    }

    /** 发起 2FA 绑定 */
    public Map<String, Object> begin2fa(Long adminId, String username) {
        return twoFactor.beginSetup("admin", adminId, username);
    }

    /** 提交 6 位码完成绑定 */
    public Map<String, Object> confirm2fa(String setupToken, String code) {
        return twoFactor.confirmSetup(setupToken, code);
    }

    /** 关闭 2FA（需当前 TOTP 校验） */
    public boolean disable2fa(Long adminId, String code) {
        return twoFactor.disable("admin", adminId, code);
    }

    /** 当前管理员信息 */
    public Map<String, Object> me(Long adminId) {
        Admin a = mapper.selectById(adminId);
        if (a == null) {
            throw new BusinessException("管理员不存在", 404);
        }
        Map<String, Object> out = toMap(a);
        out.put("two_factor_enabled", twoFactor.isEnabled("admin", adminId));
        return out;
    }

    /** 修改自己的密码 */
    public void changePassword(Long adminId, String oldPwd, String newPwd) {
        if (oldPwd == null || newPwd == null || newPwd.isBlank()) {
            throw new BusinessException("请填写旧密码与新密码");
        }
        // 先做不依赖数据库的强度校验，弱密码在查库前就拒绝
        String weak = PasswordPolicy.validate(newPwd, null);
        if (weak != null) {
            throw new BusinessException(weak);
        }
        Admin a = mapper.selectById(adminId);
        if (a == null) {
            throw new BusinessException("管理员不存在", 404);
        }
        if (!encoder.matches(oldPwd, a.getPassword())) {
            throw new BusinessException("旧密码不正确");
        }
        String withUser = PasswordPolicy.validate(newPwd, a.getUsername());
        if (withUser != null) {
            throw new BusinessException(withUser);
        }
        a.setPassword(encoder.encode(newPwd));
        mapper.updateById(a);
    }

    private Map<String, Object> toMap(Admin a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("username", a.getUsername());
        m.put("role", a.getRole());
        m.put("enabled", a.getEnabled());
        m.put("last_login_time", a.getLastLoginTime());
        m.put("last_login_ip", a.getLastLoginIp());
        m.put("create_time", a.getCreateTime());
        return m;
    }
}
