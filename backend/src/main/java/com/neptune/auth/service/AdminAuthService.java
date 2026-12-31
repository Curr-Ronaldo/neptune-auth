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
 * 管理员认证。
 */
@Service
public class AdminAuthService {

    private final AdminMapper mapper;
    private final AdminTokenService tokenService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminAuthService(AdminMapper mapper, AdminTokenService tokenService) {
        this.mapper = mapper;
        this.tokenService = tokenService;
    }

    /** 登录 */
    public Map<String, Object> login(String username, String password, String clientIp) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("请输入账号和密码");
        }
        Admin a = mapper.selectOne(new LambdaQueryWrapper<Admin>()
                .eq(Admin::getUsername, username.trim()));
        if (a == null || !encoder.matches(password, a.getPassword())) {
            throw new BusinessException("账号或密码错误", 401);
        }
        if (a.getEnabled() == null || a.getEnabled() != 1) {
            throw new BusinessException("该管理员账号已被停用", 403);
        }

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

    /** 当前管理员信息 */
    public Map<String, Object> me(Long adminId) {
        Admin a = mapper.selectById(adminId);
        if (a == null) {
            throw new BusinessException("管理员不存在", 404);
        }
        return toMap(a);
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
