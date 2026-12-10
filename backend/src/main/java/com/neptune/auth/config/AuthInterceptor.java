package com.neptune.auth.config;

import com.neptune.auth.common.BusinessException;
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

    public AuthInterceptor(TokenService tokenService, AgentPermissionService permService) {
        this.tokenService = tokenService;
        this.permService = permService;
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
        if (path.startsWith("/api/v1/agent/cards")) {
            return "GET".equalsIgnoreCase(method) ? "cards:view" : "cards:disable";
        }
        if (path.startsWith("/api/v1/agent/card-types")) {
            return "GET".equalsIgnoreCase(method) ? "cardTypes:view" : "cardTypes:edit";
        }
        if (path.startsWith("/api/v1/agent/generate-batches")) return "batches:view";
        if (path.startsWith("/api/v1/agent/redeem-orders")) return "redeemOrders:view";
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

        String perm = requiredPerm(request.getMethod(), path);
        if (perm != null) {
            permService.require(payload.agentId(), perm, "当前代理未分配该操作权限（" + perm + "）");
        }

        request.setAttribute(ATTR_AGENT_ID, payload.agentId());
        request.setAttribute(ATTR_AGENT_NAME, payload.username());
        return true;
    }
}
