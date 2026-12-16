package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.AdminSystemService;
import com.neptune.auth.service.AdminUserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端用户管理（Neptune 注册账号）。
 *
 * GET  /api/v1/admin/users                      用户列表
 * GET  /api/v1/admin/users/{id}                 用户详情
 * POST /api/v1/admin/users/{id}/extend          加时
 * POST /api/v1/admin/users/{id}/ban             封停
 * POST /api/v1/admin/users/{id}/unban           解封
 * POST /api/v1/admin/users/{id}/reset-pwd       重置密码
 * POST /api/v1/admin/users/{id}/rebind          换绑机器码
 * POST /api/v1/admin/users/{id}/delete          删除账号
 */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final AdminUserService service;
    private final AdminSystemService systemService;

    public AdminUserController(AdminUserService service, AdminSystemService systemService) {
        this.service = service;
        this.systemService = systemService;
    }

    private static void requireAdmin(HttpServletRequest request) {
        if (request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID) == null) {
            throw new BusinessException("未登录", 401);
        }
    }

    private static Long adminId(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        return v == null ? 0L : (Long) v;
    }

    private static String adminName(HttpServletRequest r) {
        Object v = r.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? "admin" : String.valueOf(v);
    }

    private static String ip(HttpServletRequest r) {
        String xff = r.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int c = xff.indexOf(',');
            return c > 0 ? xff.substring(0, c).trim() : xff.trim();
        }
        return r.getRemoteAddr();
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String status,
                                    @RequestParam(name = "user_id", required = false) Long userId,
                                    @RequestParam(name = "sort_by", required = false) String sortBy,
                                    @RequestParam(name = "sort_dir", required = false) String sortDir,
                                    @RequestParam(required = false) String name,
                                    @RequestParam(required = false) String card,
                                    @RequestParam(name = "bind_ip", required = false) String bindIp,
                                    @RequestParam(required = false) String machine,
                                    @RequestParam(name = "login_ip", required = false) String loginIp,
                                    @RequestParam(name = "reg_from", required = false) String regFrom,
                                    @RequestParam(name = "reg_to", required = false) String regTo,
                                    HttpServletRequest request) {
        requireAdmin(request);
        return service.list(page, pageSize, keyword, status, userId, sortBy, sortDir,
                name, card, bindIp, machine, loginIp, regFrom, regTo);
    }

    /** 管理员新增用户 */
    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        Long aid = adminId(request);
        Map<String, Object> res = service.create(
                str(body.get("username")), str(body.get("password")),
                str(body.get("machine_code")), str(body.get("remark")));
        systemService.audit(aid, adminName(request), "user.create",
                str(body.get("username")), null, null, ip(request));
        return res;
    }

    /** 当前筛选条件下的全部用户 ID（全选筛选结果） */
    @GetMapping("/ids")
    public Map<String, Object> ids(@RequestParam(required = false) String keyword,
                                   @RequestParam(required = false) String status,
                                   @RequestParam(name = "user_id", required = false) Long userId,
                                   @RequestParam(required = false) String name,
                                   @RequestParam(required = false) String card,
                                   @RequestParam(name = "bind_ip", required = false) String bindIp,
                                   @RequestParam(required = false) String machine,
                                   @RequestParam(name = "login_ip", required = false) String loginIp,
                                   @RequestParam(name = "reg_from", required = false) String regFrom,
                                   @RequestParam(name = "reg_to", required = false) String regTo,
                                   HttpServletRequest request) {
        requireAdmin(request);
        return service.listIds(keyword, status, userId, name, card, bindIp,
                machine, loginIp, regFrom, regTo);
    }

    /** 批量封卡预览 */
    @PostMapping("/card-ban/preview")
    public Map<String, Object> previewCardBan(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        requireAdmin(request);
        return service.previewCardBan(body);
    }

    /** 批量封卡 */
    @PostMapping("/card-ban")
    public Map<String, Object> banCards(@RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        requireAdmin(request);
        Long aid = adminId(request);
        Map<String, Object> res = service.banCards(body, aid);
        systemService.audit(aid, adminName(request), "user.card_ban",
                "cards:" + res.get("affected_cards"),
                "reason=" + str(body.get("reason")),
                "matched=" + res.get("matched_cards") + ",affected=" + res.get("affected_cards")
                        + ",skipped=" + res.get("skipped_cards"),
                ip(request));
        return res;
    }

    /** 批量加时预览 */
    @PostMapping("/card-extend/preview")
    public Map<String, Object> previewCardExtend(@RequestBody Map<String, Object> body,
                                                 HttpServletRequest request) {
        requireAdmin(request);
        return service.previewCardExtend(body);
    }

    /** 批量加时 */
    @PostMapping("/card-extend")
    public Map<String, Object> extendCards(@RequestBody Map<String, Object> body,
                                           HttpServletRequest request) {
        requireAdmin(request);
        Long aid = adminId(request);
        Map<String, Object> res = service.extendCards(body, aid);
        systemService.audit(aid, adminName(request), "user.card_extend",
                "cards:" + res.get("affected_cards"),
                "days=" + res.get("days") + ",reason=" + str(body.get("reason")),
                "matched=" + res.get("matched_cards") + ",affected=" + res.get("affected_cards")
                        + ",skipped=" + res.get("skipped_cards"),
                ip(request));
        return res;
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.detail(id);
    }

    /** 通用编辑（密码 / 绑定机器码 / 到期时间 / 状态） */
    @PostMapping("/{id}/update")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        Long aid = adminId(request);
        Map<String, Object> res = service.update(id,
                str(body.get("password")),
                str(body.get("machine_code")),
                str(body.get("expire_at")),
                str(body.get("status")));
        systemService.audit(aid, adminName(request), "user.update", "#" + id,
                null, null, ip(request));
        return res;
    }

    /** 充值记录（卡密消费轨迹） */
    @GetMapping("/{id}/recharge-records")
    public Map<String, Object> rechargeRecords(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.rechargeRecords(id);
    }

    @PostMapping("/{id}/extend")
    public Map<String, Object> extend(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);
        return service.extend(id, intVal(body.get("days"), 0), str(body.get("reason")));
    }

    @PostMapping("/{id}/ban")
    public Map<String, Object> ban(@PathVariable Long id,
                                   @RequestBody(required = false) Map<String, Object> body,
                                   HttpServletRequest request) {
        requireAdmin(request);
        String reason = body == null ? null : str(body.get("reason"));
        return service.setBanned(id, true, body == null ? null : str(body.get("reason")),
                body == null ? null : str(body.get("expire_at")));
    }

    @PostMapping("/{id}/unban")
    public Map<String, Object> unban(@PathVariable Long id, HttpServletRequest request) {
        requireAdmin(request);
        return service.setBanned(id, false, null, null);
    }

    @PostMapping("/{id}/reset-pwd")
    public Map<String, Object> resetPwd(@PathVariable Long id,
                                        @RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        requireAdmin(request);
        return service.resetPassword(id, str(body.get("password")));
    }

    @PostMapping("/{id}/rebind")
    public Map<String, Object> rebind(@PathVariable Long id,
                                      @RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        requireAdmin(request);
        return service.rebind(id, str(body.get("machine_code")));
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

    private static int intVal(Object o, int def) {
        if (o == null) return def;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
