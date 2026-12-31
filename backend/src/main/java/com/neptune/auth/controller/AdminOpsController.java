package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminCardService;
import com.neptune.auth.service.CardTypeService;
import com.neptune.auth.service.AdminPricingService;
import com.neptune.auth.service.AdminQueryService;
import com.neptune.auth.service.AdminSystemService;
import com.neptune.auth.service.ClientLoginGuardService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 管理端其余模块接口（卡密 / 批次 / 记录 / 加时 / 定价 / 充值码 / 资金 / 系统）。
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminOpsController {

    private final AdminQueryService queryService;
    private final AdminCardService cardService;
    private final CardTypeService cardTypeService;
    private final AdminPricingService pricingService;
    private final AdminSystemService systemService;
    private final ClientLoginGuardService loginGuard;

    public AdminOpsController(AdminQueryService queryService,
                              AdminCardService cardService,
                              CardTypeService cardTypeService,
                              AdminPricingService pricingService,
                              AdminSystemService systemService, ClientLoginGuardService loginGuard) {
        this.queryService = queryService;
        this.cardService = cardService;
        this.cardTypeService = cardTypeService;
        this.pricingService = pricingService;
        this.systemService = systemService;
        this.loginGuard = loginGuard;
    }

    private static String adminRole(HttpServletRequest r) {
        Object role = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ROLE);
        return role == null ? null : String.valueOf(role);
    }

    @PostMapping("/cards/{id}/unlock-login-guard")
    public Map<String, Object> unlockLoginGuard(@PathVariable Long id, HttpServletRequest r) {
        return loginGuard.unlockByAdmin(id, adminId(r), adminRole(r));
    }

    @PostMapping("/cards/{id}/unban")
    public Map<String, Object> unbanCard(@PathVariable Long id, HttpServletRequest r) {
        return loginGuard.unbanByAdmin(id, adminId(r), adminRole(r));
    }

    private static Long adminId(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        if (v == null) throw new BusinessException("未登录", 401);
        return (Long) v;
    }

    private static String adminName(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? "admin" : String.valueOf(v);
    }

    private static String ip(HttpServletRequest r) {
        return ClientIpUtils.ipv4(r);
    }

    // ══ 卡密 ═══════════════════════════════════════════════════════

    @GetMapping("/cards")
    public Map<String, Object> cards(@RequestParam(defaultValue = "1") int page,
                                     @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                     @RequestParam(required = false) String keyword,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(name = "agent_id", required = false) Long agentId,
                                     @RequestParam(name = "card_type_id", required = false) Long typeId,
                                     @RequestParam(name = "batch_id", required = false) String batchId,
                                     @RequestParam(name = "created_from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
                                     @RequestParam(name = "created_to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
                                     HttpServletRequest r) {
        adminId(r);
        Map<String, Object> result = queryService.cards(page, pageSize, keyword, status, agentId, typeId, batchId, createdFrom, createdTo);
        boolean superadmin = "superadmin".equals(adminRole(r));
        if (result.get("items") instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> raw) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> row = (Map<String, Object>) raw;
                    row.put("can_unlock", superadmin && (Integer.valueOf(1).equals(row.get("login_guard_locked"))
                            || "disabled".equals(row.get("status"))));
                }
            }
        }
        return result;
    }

    /** 作者端生成平台卡密；兼容显式传入 agent_id 的旧代生成请求 */
    @PostMapping("/generate")
    public Map<String, Object> generateCards(@RequestBody Map<String, Object> body,
                                             HttpServletRequest r) {
        adminId(r);

        Long agentId = null;
        Object rawAgent = body.get("agent_id");
        if (rawAgent != null && !"".equals(String.valueOf(rawAgent))) {
            try { agentId = Long.valueOf(String.valueOf(rawAgent)); } catch (NumberFormatException ignored) { }
        }
        Long typeId = null;
        Object rawType = body.get("card_type_id");
        if (rawType != null) {
            try { typeId = Long.valueOf(String.valueOf(rawType)); } catch (NumberFormatException ignored) { }
        }
        if (typeId == null) {
            throw new BusinessException("请选择卡密类型", 400);
        }

        int count = 1;
        Object rawCount = body.get("count");
        if (rawCount != null) {
            try { count = Integer.parseInt(String.valueOf(rawCount)); } catch (NumberFormatException ignored) { }
        }
        String remark = body.get("remark") == null ? null : String.valueOf(body.get("remark"));

        if (agentId == null) {
            if (!"superadmin".equals(adminRole(r))) {
                throw new BusinessException("仅超级管理员可生成平台卡密", 403);
            }
            return cardService.generate(null, typeId, count, remark);
        }
        return cardService.generate(agentId, typeId, count, remark);
    }

    @PostMapping("/cards/{id}/disable")
    public Map<String, Object> disableCard(@PathVariable Long id,
                                           @RequestBody(required = false) Map<String, Object> body,
                                           HttpServletRequest r) {
        adminId(r);
        String reason = body == null ? null : str(body.get("reason"));
        return cardService.disable(id, reason, adminId(r));
    }

    @PostMapping("/cards/{id}/enable")
    public Map<String, Object> enableCard(@PathVariable Long id, HttpServletRequest r) {
        adminId(r);
        return cardService.enable(id, adminId(r), adminRole(r));
    }

    @PostMapping("/cards/{id}/void")
    public Map<String, Object> voidCard(@PathVariable Long id,
                                        @RequestBody(required = false) Map<String, Object> body,
                                        HttpServletRequest r) {
        adminId(r);
        String reason = body == null ? null : str(body.get("reason"));
        return cardService.voidCard(id, reason);
    }

    @PostMapping("/cards/{id}/extend")
    public Map<String, Object> extendCard(@PathVariable Long id,
                                          @RequestBody Map<String, Object> body,
                                          HttpServletRequest r) {
        adminId(r);
        return cardService.extendOne(id, intVal(body.get("days"), 0), str(body.get("reason")));
    }

    @PostMapping("/cards/{id}/unbind")
    public Map<String, Object> unbindCard(@PathVariable Long id, HttpServletRequest r) {
        adminId(r);
        return cardService.unbind(id);
    }

    @PostMapping("/cards/{id}/transfer")
    public Map<String, Object> transferCard(@PathVariable Long id,
                                            @RequestBody Map<String, Object> body,
                                            HttpServletRequest r) {
        adminId(r);
        return cardService.transfer(id, longVal(body.get("agent_id")));
    }

    @PostMapping("/cards/batch")
    public Map<String, Object> batchCards(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        adminId(r);
        List<Long> ids = longList(body.get("ids"));
        return cardService.batch(ids, str(body.get("action")), str(body.get("reason")), adminId(r), adminRole(r));
    }

    // ══ 卡密类型 ═══════════════════════════════════════════════════

    @GetMapping("/card-types")
    public Map<String, Object> cardTypes(@RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String scope,
                                         HttpServletRequest r) {
        adminId(r);
        boolean ownOnly = "own".equalsIgnoreCase(scope) || "platform".equalsIgnoreCase(scope);
        return queryService.cardTypes(keyword, ownOnly);
    }

    // ══ 批次 ═══════════════════════════════════════════════════════

    /** 新建卡型（管理端默认创建平台卡型；传入 agent_id 时兼容代指定代理创建） */
    @PostMapping("/card-types")
    public Map<String, Object> createCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest r) {
        adminId(r);
        Long agentId = null;
        Object rawAgent = body.get("agent_id");
        if (rawAgent != null && !"".equals(String.valueOf(rawAgent))) {
            try { agentId = Long.valueOf(String.valueOf(rawAgent)); } catch (NumberFormatException ignored) { }
        }
        if (agentId == null) {
            agentId = 0L;
        }
        return cardTypeService.create(
                agentId,
                str(body.get("name")),
                str(body.get("prefix")),
                intOrNull(body.get("duration_days")),
                intOrNull(body.get("duration_hours")),
                decOrNull(body.get("points_per_day")),
                decOrNull(body.get("unit_price")),
                str(body.get("remark")),
                true,
                boolVal(body.get("once_per_machine")));
    }

    /** 启用/停用卡型 */
    @PostMapping("/card-types/toggle")
    public Map<String, Object> toggleCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest r) {
        adminId(r);
        Long id = longOrNull(body.get("id"));
        Object rawEnabled = body.get("enabled");
        boolean enabled = rawEnabled != null && ("1".equals(String.valueOf(rawEnabled))
                || Boolean.parseBoolean(String.valueOf(rawEnabled)));
        if (id == null) {
            throw new BusinessException("请指定卡型", 400);
        }
        Long agentId = longOrNull(body.get("agent_id"));
        return cardTypeService.toggle(agentId == null ? 0L : agentId, id, enabled);
    }

    /** 修改卡型 */
    @PostMapping("/card-types/update")
    public Map<String, Object> updateCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest r) {
        adminId(r);
        Long id = longOrNull(body.get("id"));
        if (id == null) {
            throw new BusinessException("请指定卡型", 400);
        }
        Long agentId = longOrNull(body.get("agent_id"));
        Boolean oncePerMachine = body.containsKey("once_per_machine")
                ? boolVal(body.get("once_per_machine")) : null;
        return cardTypeService.update(
                agentId == null ? 0L : agentId,
                id,
                str(body.get("name")),
                str(body.get("prefix")),
                intOrNull(body.get("duration_days")),
                intOrNull(body.get("duration_hours")),
                decOrNull(body.get("points_per_day")),
                decOrNull(body.get("unit_price")),
                str(body.get("remark")),
                true,
                oncePerMachine);
    }

    @GetMapping("/batches")
    public Map<String, Object> batches(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                       @RequestParam(name = "agent_id", required = false) Long agentId,
                                       @RequestParam(name = "batch_id", required = false) String batchId,
                                       HttpServletRequest r) {
        adminId(r);
        return queryService.batches(page, pageSize, agentId, batchId);
    }

    // ══ 领取记录 / 验证日志 ════════════════════════════════════════

    @GetMapping("/redeem-orders")
    public Map<String, Object> redeems(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) String result,
                                       @RequestParam(name = "agent_id", required = false) Long agentId,
                                       @RequestParam(required = false) String from,
                                       @RequestParam(required = false) String to,
                                       @RequestParam(name = "orderNo", required = false) String orderNo,
                                       @RequestParam(name = "cardCode", required = false) String cardCode,
                                       HttpServletRequest r) {
        adminId(r);
        return queryService.redeems(page, pageSize, keyword, result, agentId, from, to, orderNo, cardCode);
    }

    @GetMapping("/auth-logs")
    public Map<String, Object> authLogs(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                        @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String result,
                                        @RequestParam(name = "agent_id", required = false) Long agentId,
                                        @RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to,
                                        HttpServletRequest r) {
        adminId(r);
        return queryService.redeems(page, pageSize, keyword, result, agentId, from, to);
    }

    // ══ 在线会话 ═══════════════════════════════════════════════════

    @GetMapping("/sessions")
    public Map<String, Object> sessions(@RequestParam(defaultValue = "5") int minutes,
                                        HttpServletRequest r) {
        adminId(r);
        return queryService.sessions(minutes);
    }

    // ══ 批量加时 ═══════════════════════════════════════════════════

    @PostMapping("/extend/preview")
    public Map<String, Object> previewExtend(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        adminId(r);
        return cardService.previewExtend(
                str(body.get("scope")), str(body.get("scope_value")), str(body.get("add_mode")),
                intVal(body.get("add_days"), 7), decVal(body.get("add_percent")),
                str(body.get("until_date")));
    }

    @PostMapping("/extend/execute")
    public Map<String, Object> executeExtend(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        String scope = str(body.get("scope"));
        String scopeValue = str(body.get("scope_value"));
        String addMode = str(body.get("add_mode"));
        int addDays = intVal(body.get("add_days"), 7);
        Double percent = decVal(body.get("add_percent"));
        String until = str(body.get("until_date"));
        String reason = str(body.get("reason"));
        boolean includeExpired = boolVal(body.get("include_expired"));

        Map<String, Object> res = cardService.executeExtend(
                scope, scopeValue, addMode, addDays, percent, until, reason,
                aid, adminName(r), includeExpired);

        systemService.audit(aid, adminName(r), "extend.execute", scope + ":" + scopeValue,
                null, "cards=" + res.get("cards") + ", days=" + res.get("total_days"),
                ip(r));
        return res;
    }

    @PostMapping("/extend/{batchNo}/revert")
    public Map<String, Object> revertExtend(@PathVariable String batchNo, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = cardService.revertExtend(batchNo);
        systemService.audit(aid, adminName(r), "extend.revert", batchNo, null,
                "restored=" + res.get("restored"), ip(r));
        return res;
    }

    @GetMapping("/extend/logs")
    public Map<String, Object> extendLogs(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                          HttpServletRequest r) {
        adminId(r);
        return cardService.extendLogs(page, pageSize);
    }

    // ══ 定价 ═══════════════════════════════════════════════════════

    @GetMapping("/pricing")
    public Map<String, Object> pricing(HttpServletRequest r) {
        adminId(r);
        return pricingService.pricing();
    }

    @PostMapping("/pricing")
    public Map<String, Object> setPricing(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        BigDecimal price = decBig(body.get("base_price"));
        Map<String, Object> res = pricingService.setPricing(
                price, aid, adminName(r), str(body.get("note")));
        systemService.audit(aid, adminName(r), "pricing.set", "platform",
                String.valueOf(res.get("old_price")), String.valueOf(res.get("new_price")), ip(r));
        return res;
    }

    @GetMapping("/pricing/history")
    public Map<String, Object> pricingHistory(HttpServletRequest r) {
        adminId(r);
        return pricingService.pricingHistory();
    }

    // ══ 折扣活动 ═══════════════════════════════════════════════════

    @GetMapping("/campaigns")
    public Map<String, Object> campaigns(HttpServletRequest r) {
        adminId(r);
        return pricingService.campaigns();
    }

    @PostMapping("/campaigns")
    public Map<String, Object> saveCampaign(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        Long id = longVal(body.get("id"));
        return pricingService.saveCampaign(
                id, str(body.get("name")), decBig(body.get("discount")),
                str(body.get("scope")), str(body.get("scope_value")),
                str(body.get("start_time")), str(body.get("end_time")),
                boolVal(body.get("enabled")), str(body.get("note")), aid);
    }

    @PostMapping("/campaigns/{id}/toggle")
    public Map<String, Object> toggleCampaign(@PathVariable Long id,
                                              @RequestBody Map<String, Object> body,
                                              HttpServletRequest r) {
        adminId(r);
        return pricingService.toggleCampaign(id, boolVal(body.get("enabled")));
    }

    @PostMapping("/campaigns/{id}/delete")
    public Map<String, Object> deleteCampaign(@PathVariable Long id, HttpServletRequest r) {
        adminId(r);
        return pricingService.deleteCampaign(id);
    }

    // ══ 充值码 ═════════════════════════════════════════════════════

    @GetMapping("/recharge-codes")
    public Map<String, Object> codes(@RequestParam(defaultValue = "1") int page,
                                     @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String keyword,
                                     HttpServletRequest r) {
        adminId(r);
        return pricingService.codes(page, pageSize, status, keyword);
    }

    @PostMapping("/recharge-codes/generate")
    public Map<String, Object> generateCodes(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = pricingService.generateCodes(
                decBig(body.get("amount")), intVal(body.get("count"), 1),
                intVal(body.get("valid_days"), 0), longVal(body.get("agent_id")),
                str(body.get("note")));
        systemService.audit(aid, adminName(r), "recharge.generate", "batch",
                null, "count=" + res.get("count") + ", amount=" + body.get("amount"), ip(r));
        return res;
    }

    @PostMapping("/recharge-codes/{id}/void")
    public Map<String, Object> voidCode(@PathVariable Long id, HttpServletRequest r) {
        adminId(r);
        return pricingService.voidCode(id);
    }

    // ══ 资金 ═══════════════════════════════════════════════════════

    @GetMapping("/ledger")
    public Map<String, Object> ledger(@RequestParam(defaultValue = "1") int page,
                                      @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                      @RequestParam(name = "agent_id", required = false) Long agentId,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(name = "biz_type", required = false) String bizType,
                                      @RequestParam(required = false) Integer days,
                                      HttpServletRequest r) {
        adminId(r);
        return pricingService.ledger(page, pageSize, agentId, keyword, bizType, days);
    }

    @GetMapping("/ledger/summary")
    public Map<String, Object> ledgerSummary(@RequestParam(name = "agent_id", required = false) Long agentId,
                                             @RequestParam(required = false) Integer days,
                                             HttpServletRequest r) {
        adminId(r);
        return pricingService.ledgerSummary(agentId, days);
    }

    @GetMapping("/ledger/agents")
    public Map<String, Object> agentLedgerSummary(@RequestParam(required = false) Integer days,
                                                  HttpServletRequest r) {
        adminId(r);
        return pricingService.agentLedgerSummary(days);
    }

    @GetMapping("/ledger/monthly")
    public Map<String, Object> ledgerMonthly(@RequestParam(defaultValue = "6") Integer months,
                                             HttpServletRequest r) {
        adminId(r);
        return pricingService.ledgerMonthly(months);
    }

    @GetMapping("/settlement")
    public Map<String, Object> settlement(@RequestParam(required = false) String period,
                                          HttpServletRequest r) {
        adminId(r);
        return pricingService.settlement(period);
    }

    // ══ 系统 ═══════════════════════════════════════════════════════

    @GetMapping("/admins")
    public Map<String, Object> admins(HttpServletRequest r) {
        adminId(r);
        return systemService.admins();
    }

    @PostMapping("/admins")
    public Map<String, Object> createAdmin(@RequestBody Map<String, Object> body, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = systemService.createAdmin(
                str(body.get("username")), str(body.get("password")), str(body.get("role")));
        systemService.audit(aid, adminName(r), "admin.create",
                str(body.get("username")), null, str(body.get("role")), ip(r));
        return res;
    }

    @PostMapping("/admins/{id}/update")
    public Map<String, Object> updateAdmin(@PathVariable Long id,
                                           @RequestBody Map<String, Object> body,
                                           HttpServletRequest r) {
        Long aid = adminId(r);
        Integer enabled = body.get("enabled") == null ? null : (boolVal(body.get("enabled")) ? 1 : 0);
        Map<String, Object> res = systemService.updateAdmin(id, str(body.get("role")), enabled);
        systemService.audit(aid, adminName(r), "admin.update", "#" + id, null,
                str(body.get("role")), ip(r));
        return res;
    }

    @PostMapping("/admins/{id}/delete")
    public Map<String, Object> deleteAdmin(@PathVariable Long id, HttpServletRequest r) {
        Long aid = adminId(r);
        Map<String, Object> res = systemService.deleteAdmin(id, aid);
        systemService.audit(aid, adminName(r), "admin.delete", "#" + id, null, null, ip(r));
        return res;
    }

    @GetMapping("/audit")
    public Map<String, Object> audit(@RequestParam(defaultValue = "1") int page,
                                     @RequestParam(name = "page_size", defaultValue = "30") int pageSize,
                                     @RequestParam(required = false) String keyword,
                                     HttpServletRequest r) {
        adminId(r);
        return systemService.auditLogs(page, pageSize, keyword);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intVal(Object o, int def) {
        if (o == null) return def;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static Long longVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double decVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal decBig(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal b) return b;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean boolVal(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private static List<Long> longList(Object o) {
        List<Long> out = new java.util.ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object item : list) {
                Long v = longVal(item);
                if (v != null) out.add(v);
            }
        }
        return out;
    }

    private static Long longOrNull(Object o) {
        if (o == null || "".equals(String.valueOf(o))) return null;
        try { return Long.valueOf(String.valueOf(o)); } catch (NumberFormatException e) { return null; }
    }

    private static Integer intOrNull(Object o) {
        if (o == null || "".equals(String.valueOf(o))) return null;
        try { return Integer.valueOf(String.valueOf(o)); } catch (NumberFormatException e) { return null; }
    }

    private static java.math.BigDecimal decOrNull(Object o) {
        if (o == null || "".equals(String.valueOf(o))) return null;
        try { return new java.math.BigDecimal(String.valueOf(o)); } catch (NumberFormatException e) { return null; }
    }
}
