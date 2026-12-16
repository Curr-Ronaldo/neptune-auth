package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminAgentService;
import com.neptune.auth.service.AgentSubAgentService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 管理端代理管理。
 *
 * GET  /api/v1/admin/agents                        列表
 * GET  /api/v1/admin/agents/{id}/detail            代理详情
 * POST /api/v1/admin/agents                        新增
 * POST /api/v1/admin/agents/{id}/discount          改折扣
 * POST /api/v1/admin/agents/{id}/unit-price        改专属单价
 * POST /api/v1/admin/agents/{id}/balance           调余额
 * POST /api/v1/admin/agents/{id}/reset-pwd         重置密码
 * POST /api/v1/admin/agents/{id}/toggle            封禁/解封
 * POST /api/v1/admin/agents/{id}/limits            改上限
 * POST /api/v1/admin/agents/{id}/delete            删除
 */
@RestController
@RequestMapping("/api/v1/admin/agents")
public class AdminAgentController {

    private final AdminAgentService service;
    private final AgentSubAgentService detailService;

    public AdminAgentController(AdminAgentService service, AgentSubAgentService detailService) {
        this.service = service;
        this.detailService = detailService;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String status,
                                    HttpServletRequest request) {
        requireAdmin(request);
        return service.list(page, pageSize, keyword, status);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);
        return service.create(
                str(body.get("username")),
                str(body.get("password")),
                dec(body.get("discount")),
                dec(body.get("unit_price")),
                dec(body.get("balance")),
                intVal(body.get("max_batch")),
                bool(body.get("can_create_type")),
                str(body.get("note")));
    }

    /** 代理总览树 */
    @GetMapping("/tree")
    public Map<String, Object> tree(HttpServletRequest request) {
        requireAdmin(request);
        return service.tree();
    }

    /** 调整上级代理 */
    @PostMapping("/{id}/parent")
    public Map<String, Object> setParent(@PathVariable Long id,
                                         @RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        requireAdmin(request);
        return service.setParent(id, longVal(body.get("parent_id")));
    }

    @GetMapping("/{id}/detail")
    public Map<String, Object> detail(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return detailService.detailForAdmin(id);
    }

    @PostMapping("/{id}/discount")
    public Map<String, Object> discount(@PathVariable Long id,
                                        @RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        requireAdmin(request);
        return service.updateDiscount(id, dec(body.get("discount")));
    }

    @PostMapping("/{id}/unit-price")
    public Map<String, Object> unitPrice(@PathVariable Long id,
                                         @RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        requireAdmin(request);
        return service.updateUnitPrice(id, dec(body.get("unit_price")));
    }

    @PostMapping("/{id}/balance")
    public Map<String, Object> balance(@PathVariable Long id,
                                       @RequestBody Map<String, Object> body,
                                       HttpServletRequest request) {
        requireAdmin(request);
        return service.adjustBalance(id, dec(body.get("amount")), str(body.get("mode")), str(body.get("note")));
    }

    @PostMapping("/{id}/reset-pwd")
    public Map<String, Object> resetPwd(@PathVariable Long id,
                                        @RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        requireAdmin(request);
        return service.resetPassword(id, str(body.get("password")));
    }

    @PostMapping("/{id}/toggle")
    public Map<String, Object> toggle(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);
        Boolean en = bool(body.get("enabled"));
        if (en == null) {
            throw new BusinessException("缺少 enabled");
        }
        return service.setEnabled(id, en);
    }

    @PostMapping("/{id}/limits")
    public Map<String, Object> limits(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);
        return service.updateLimits(id, intVal(body.get("max_batch")), bool(body.get("can_create_type")));
    }

    @PostMapping("/{id}/delete")
    public Map<String, Object> delete(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.delete(id);
    }

    // ── 工具 ────────────────────────────────────────────────────────

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Long longVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        String s = String.valueOf(o).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer intVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal dec(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal b) return b;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean bool(Object o) {
        if (o == null) return null;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim();
        if ("1".equals(s) || "true".equalsIgnoreCase(s)) return true;
        if ("0".equals(s) || "false".equalsIgnoreCase(s)) return false;
        return null;
    }
}
