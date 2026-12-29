package com.neptune.auth.config;

import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.service.AgentLoginGuardService;
import com.neptune.auth.service.AgentPermissionService;
import com.neptune.auth.service.TokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 认证拦截器：校验 Authorization: Bearer {token}，
 * 通过后把当前代理商 ID 写入 request attribute 供 Controller 取用。
 *
 * 放行路径：/api/v1/agent/login、/api/v1/client/**（客户端校验走卡密自身，不用令牌）
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String ATTR_AGENT_ID = "agentId";
    public static final String ATTR_AGENT_NAME = "agentName";

    private final TokenService tokenService;
    private final AgentPermissionService permService;
    private final AgentMapper agentMapper;
    private final AgentLoginGuardService loginGuard;

    public AuthInterceptor(TokenService tokenService, AgentPermissionService permService, AgentMapper agentMapper,
                          AgentLoginGuardService loginGuard) {
        this.tokenService = tokenService;
        this.permService = permService;
        this.agentMapper = agentMapper;
        this.loginGuard = loginGuard;
    }

    /**
     * 请求 → 所需权限 key。
     *
     * 未配置权限的代理不受影响（has() 对空集合返回 true）。
     */
    private static String requiredPerm(String method, String path) {
        if (path.startsWith("/api/v1/agent/login") || path.startsWith("/api/v1/agent/me")
                || path.startsWith("/api/v1/agent/logout") || path.startsWith("/api/v1/agent/password")
                || path.startsWith("/api/v1/agent/notice")) {
            return null;
        }
        if (path.startsWith("/api/v1/agent/dashboard")) return "dashboard:view";
        if (path.startsWith("/api/v1/agent/generate")) return "generate:create";
        if (path.startsWith("/api/v1/agent/cards/batch-action")) return "cards:disable";
        if (path.matches("/api/v1/agent/cards/[0-9]+/(unlock-login-guard|unban)")) return "cards:enable";
        if (path.startsWith("/api/v1/agent/cards")) {
            return "GET".equalsIgnoreCase(method) ? "cards:view" : "cards:disable";
        }
        // 卡密类型：查看不设门槛（无 cardTypes:view 时代理改用平台卡型，见 CardTypeService.list）
        if (path.startsWith("/api/v1/agent/card-types/toggle")) return "cardTypes:toggle";
        if (path.startsWith("/api/v1/agent/card-types/update")) return "cardTypes:edit";
        if (path.startsWith("/api/v1/agent/card-types")) {
            return "GET".equalsIgnoreCase(method) ? null : "cardTypes:create";
        }
        if (path.startsWith("/api/v1/agent/generate-batches")) return "batches:view";
        if (path.startsWith("/api/v1/agent/redeem-orders")) return "redeemOrders:view";
        // 下级代理（发展下级、调价、划拨等）
        if (path.startsWith("/api/v1/agent/sub-agents")) {
            if ("GET".equalsIgnoreCase(method)) return "subAgents:view";
            if (path.endsWith("/price")) return "subAgents:price";
            if (path.endsWith("/transfer")) return "subAgents:transfer";
            if (path.endsWith("/limits")) return "subAgents:limits";
            if (path.endsWith("/reset-password")) return "subAgents:resetPwd";
            if (path.endsWith("/toggle")) return "subAgents:toggle";
            if (path.endsWith("/unlock-login")) return "subAgents:unlock";
            return "subAgents:create";
        }
        if (path.startsWith("/api/v1/agent/recharge")) {
            return "GET".equalsIgnoreCase(method) ? "recharge:view" : "recharge:create";
        }
        if (path.startsWith("/api/v1/agent/ledger")) return "ledger:view";
        if (path.startsWith("/api/v1/agent/logs")) return "logs:view";
        return null;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (path.startsWith("/api/v1/agent/login") || path.startsWith("/api/v1/client/")) {
            return true;
        }

        String auth = request.getHeader("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            throw new BusinessException("未登录", 401);
        }
        String token = auth.substring(7).trim();
        TokenService.Payload payload = tokenService.verify(token);
        if (payload == null) {
            throw new BusinessException("登录已过期，请重新登录", 401);
        }

        Agent agent = agentMapper.selectById(payload.agentId());
        if (agent == null) {
            throw new BusinessException("代理账号不存在或已删除", 401);
        }
        if (agent.getEnabled() == null || agent.getEnabled() != 1) {
            throw new BusinessException("代理账号已停用", 403);
        }
        if (loginGuard.isFrozen(agent.getId())) {
            throw new BusinessException("代理账号已冻结，请联系上级代理解除", 403);
        }
        boolean mustChangePassword = agent.getMustChangePwd() != null && agent.getMustChangePwd() == 1;
        boolean passwordRoute = path.equals("/api/v1/agent/me")
                || path.equals("/api/v1/agent/password")
                || path.equals("/api/v1/agent/logout");
        if (mustChangePassword && !passwordRoute) {
            throw new ApiCodeException("must_change_password", "首次登录或密码重置后，请先修改登录密码", 403);
        }

        String perm = requiredPerm(request.getMethod(), path);
        if (perm != null) {
            permService.require(payload.agentId(), perm, "当前代理未分配该操作权限（" + perm + "）");
        }

        request.setAttribute(ATTR_AGENT_ID, payload.agentId());
        request.setAttribute(ATTR_AGENT_NAME, payload.username());
        return true;
    }
}
