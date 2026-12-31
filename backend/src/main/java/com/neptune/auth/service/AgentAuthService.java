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
 */
@Service
public class AgentAuthService {

    private final AgentMapper agentMapper;
    private final TokenService tokenService;
    private final com.neptune.auth.service.AgentPermissionService permService;
    private final LogService logService;
    private final AgentLoginGuardService loginGuard;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AgentAuthService(AgentMapper agentMapper, TokenService tokenService, LogService logService,
                            com.neptune.auth.service.AgentPermissionService permService,
                            AgentLoginGuardService loginGuard) {
        this.agentMapper = agentMapper;
        this.tokenService = tokenService;
        this.logService = logService;
        this.permService = permService;
        this.loginGuard = loginGuard;
    }

    /** 登录，返回 {ok, token, must_change_password, ...} */
    public Map<String, Object> login(String username, String password, String clientIp) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("账号和密码不能为空");
        }
        Agent agent = agentMapper.selectOne(
                new LambdaQueryWrapper<Agent>().eq(Agent::getUsername, username.trim()));
        if (agent != null && loginGuard.isFrozen(agent.getId())) {
            logService.write("agent", "login", "warn",
                    "账号因密码错误次数过多而冻结：" + username, "agent:" + username, clientIp);
            throw new BusinessException("代理账号已冻结，请联系上级代理解除", 423);
        }
        if (agent == null || !encoder.matches(password, agent.getPassword())) {
            boolean frozen = agent != null && loginGuard.recordFailure(agent.getId());
            logService.write("agent", "login", "warn",
                    "登录失败：" + username, "agent:" + username, clientIp);
            if (frozen) {
                throw new BusinessException("代理账号已冻结，请联系上级代理解除", 423);
            }
            throw new BusinessException("用户名或密码错误", 401);
        }
        if (agent.getEnabled() == null || agent.getEnabled() != 1) {
            throw new BusinessException("账号已停用", 403);
        }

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
        return out;
    }

    /** 修改密码 */
    public void changePassword(Long agentId, String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 6) {
            throw new BusinessException("新密码至少 6 位");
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
