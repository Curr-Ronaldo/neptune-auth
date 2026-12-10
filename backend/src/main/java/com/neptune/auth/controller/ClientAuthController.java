package com.neptune.auth.controller;

import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.service.ClientAuthService;
import com.neptune.auth.service.ClientMetaService;
import com.neptune.auth.service.ClientRechargeService;
import com.neptune.auth.service.ClientUnbindService;
import com.neptune.auth.service.RedeemService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Neptune 客户端接口（无需代理商令牌，凭证是账号会话或卡密本身）。
 *
 * ── 账号 ────────────────────────────────────────────────────────
 * POST /api/v1/client/register        注册 {username, password, hwid, card?}
 * POST /api/v1/client/login           登录 {username, password, hwid}
 * POST /api/v1/client/heartbeat       心跳 {session_id, hwid}        → 滚动续期 / force_exit
 * POST /api/v1/client/logout          退出 {session_id}
 * POST /api/v1/client/password        改密 {username, super_password|old_password, new_password}
 * POST /api/v1/client/unbind          解绑设备 {username, password}
 *
 * ── 卡密 ────────────────────────────────────────────────────────
 * POST /api/v1/client/recharge        卡密充进账号 {session_id | username+password, code, machine_code}
 * POST /api/v1/client/redeem          验证并激活（老模式：卡密 ↔ 机器）{session_id 或 code, code, hwid}
 * GET  /api/v1/client/status          查询卡密状态 ?code=
 *
 * ── 元信息 ──────────────────────────────────────────────────────
 * GET  /api/v1/client/version         版本 / 强更 / 停服 / 心跳间隔 ?soft=&v=
 * GET  /api/v1/client/bulletin        公告
 *
 * 所有请求都可以带 client_ip，不传则从请求头/连接取。
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientAuthController {

    private final ClientAuthService authService;
    private final RedeemService redeemService;
    private final ClientRechargeService rechargeService;
    private final ClientUnbindService unbindService;
    private final ClientMetaService metaService;

    public ClientAuthController(ClientAuthService authService,
                               RedeemService redeemService,
                               ClientRechargeService rechargeService,
                               ClientUnbindService unbindService,
                               ClientMetaService metaService) {
        this.authService = authService;
        this.redeemService = redeemService;
        this.rechargeService = rechargeService;
        this.unbindService = unbindService;
        this.metaService = metaService;
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isBlank()) {
            int comma = ip.indexOf(',');
            return comma > 0 ? ip.substring(0, comma).trim() : ip.trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isBlank()) return ip.trim();
        return request.getRemoteAddr();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String ip(Map<String, Object> body, HttpServletRequest request) {
        return body.get("client_ip") == null ? clientIp(request) : str(body.get("client_ip"));
    }

    // ══ 账号 ═══════════════════════════════════════════════════════

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        return authService.register(
                str(body.get("username")),
                str(body.get("password")),
                str(body.get("hwid")),
                str(body.get("card")),
                ip(body, request),
                request.getHeader("User-Agent"));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body,
                                     HttpServletRequest request) {
        return authService.login(
                str(body.get("username")),
                str(body.get("password")),
                str(body.get("hwid")),
                ip(body, request),
                request.getHeader("User-Agent"));
    }

    @PostMapping("/heartbeat")
    public Map<String, Object> heartbeat(@RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        return authService.heartbeat(
                str(body.get("session_id")),
                str(body.get("hwid")),
                ip(body, request));
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(@RequestBody Map<String, Object> body) {
        return authService.logout(str(body.get("session_id")), str(body.get("reason")));
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody Map<String, Object> body) {
        return authService.changePassword(
                str(body.get("username")),
                str(body.get("old_password")),
                str(body.get("super_password")),
                str(body.get("new_password")));
    }

    @PostMapping("/unbind")
    public Map<String, Object> unbind(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        return unbindService.unbind(
                str(body.get("username")),
                str(body.get("password")),
                ip(body, request));
    }

    // ══ 卡密 ═══════════════════════════════════════════════════════

    /**
     * 卡密充进账号（对齐 QPLib 的 QPUserPay）。
     *
     * 身份证明二选一：
     * 1. session_id（推荐，已登录）
     * 2. username + password（未登录时充值）
     */
    @PostMapping("/recharge")
    public Map<String, Object> recharge(@RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        String ip = ip(body, request);
        String machine = str(body.get("machine_code"));
        String sessionId = str(body.get("session_id"));

        ClientUser user;
        if (sessionId != null && !sessionId.isBlank()) {
            ClientSession session = authService.requireSession(sessionId, machine, ip);
            if (machine == null || machine.isBlank()) {
                machine = session.getHwid();
            }
            user = authService.userById(session.getUserId());
        } else {
            user = authService.authenticate(
                    str(body.get("username")), str(body.get("password")), machine, ip);
        }
        return rechargeService.recharge(user, str(body.get("code")), machine, ip);
    }

    /**
     * 验证并激活卡密（老模式：卡密 ↔ 机器，不做账号归属）。
     *
     * 兼容两种调用方式：
     * 1. 带 session_id（推荐）—— 会校验会话有效性和黑名单
     * 2. 只带 code（旧版）—— 直接验证，不校验会话
     */
    @PostMapping("/redeem")
    public Map<String, Object> redeem(@RequestBody Map<String, Object> body,
                                      HttpServletRequest request) {
        String code = str(body.get("code"));
        String machine = str(body.get("machine_code"));
        String ip = ip(body, request);
        String sessionId = str(body.get("session_id"));

        // 有 session 就先校验（拦截被踢/过期/黑名单）
        if (sessionId != null && !sessionId.isBlank()) {
            authService.requireSession(sessionId, machine, ip);
        }

        return redeemService.verify(code == null ? "" : code,
                machine == null ? "" : machine, ip);
    }

    @GetMapping("/status")
    public Map<String, Object> status(@RequestParam String code) {
        return redeemService.status(code);
    }

    // ══ 元信息 ═════════════════════════════════════════════════════

    @GetMapping("/version")
    public Map<String, Object> version(@RequestParam(required = false) String soft,
                                       @RequestParam(required = false) String v) {
        return metaService.version(soft, v);
    }

    @GetMapping("/bulletin")
    public Map<String, Object> bulletin() {
        return metaService.bulletin();
    }
}
