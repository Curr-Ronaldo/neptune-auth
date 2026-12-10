package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.service.DashboardService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 仪表盘与流水接口。
 *
 * GET /api/v1/agent/dashboard         仪表盘统计
 * GET /api/v1/agent/ledger            余额流水
 * GET /api/v1/agent/ledger/summary    流水汇总
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentDashboardController {

    private final DashboardService dashboardService;

    public AgentDashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(@RequestParam(name = "trend_days", defaultValue = "7") int trendDays,
                                         HttpServletRequest request) {
        int days = Math.max(1, Math.min(30, trendDays));
        return dashboardService.overview(agentId(request), days);
    }

    @GetMapping("/ledger")
    public Map<String, Object> ledger(@RequestParam(defaultValue = "1") int page,
                                      @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                      @RequestParam(name = "biz_type", required = false) String bizType,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) Integer days,
                                      HttpServletRequest request) {
        return dashboardService.ledger(agentId(request), page, pageSize, bizType, keyword, days);
    }

    @GetMapping("/ledger/summary")
    public Map<String, Object> ledgerSummary(@RequestParam(required = false) Integer days,
                                             HttpServletRequest request) {
        return dashboardService.ledgerSummary(agentId(request), days);
    }
}
