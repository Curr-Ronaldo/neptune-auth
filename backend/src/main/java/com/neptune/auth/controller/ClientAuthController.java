package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.service.ClientAuthService;
import com.neptune.auth.service.ClientChallengeService;
import com.neptune.auth.service.ClientDeviceService;
import com.neptune.auth.service.ClientTrustService;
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
 * 所有客户端 API 均从可信代理头或连接来源解析 IP；请求体中的 client_ip 仅为兼容字段，不参与记录或判定。
 */
@RestController
@RequestMapping("/api/v1/client")
public class ClientAuthController {

    private final ClientAuthService authService;
    private final RedeemService redeemService;
    private final ClientRechargeService rechargeService;
    private final ClientUnbindService unbindService;
    private final ClientMetaService metaService;
    private final ClientChallengeService challengeService;
    private final ClientDeviceService deviceService;
    private final ClientTrustService trustService;

    public ClientAuthController(ClientAuthService authService,
                               RedeemService redeemService,
                               ClientRechargeService rechargeService,
                               ClientUnbindService unbindService,
                               ClientMetaService metaService,
                               ClientChallengeService challengeService,
                               ClientDeviceService deviceService,
                               ClientTrustService trustService) {
        this.authService = authService;
        this.redeemService = redeemService;
        this.rechargeService = rechargeService;
        this.unbindService = unbindService;
        this.metaService = metaService;
        this.challengeService = challengeService;
        this.deviceService = deviceService;
        this.trustService = trustService;
    }

    private static String clientIp(HttpServletRequest request) {
        return ClientIpUtils.ipv4(request);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** 客户端 IP 只取服务端可信请求来源；请求体中的 client_ip 仅作兼容字段，不参与记录或判定。 */
    private static String ip(HttpServletRequest request) {
        return clientIp(request);
    }

    /** 客户端上报的 5 项设备采集值；不带就返回空表（老客户端兼容） */
    @SuppressWarnings("unchecked")
    private static Map<String, String> components(Map<String, Object> body) {
        Object raw = body.get("device_components");
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (e.getKey() == null) continue;
            out.put(String.valueOf(e.getKey()),
                    e.getValue() == null ? "" : String.valueOf(e.getValue()).trim());
        }
        return out;
    }

    // ══ 挑战应答 ═══════════════════════════════════════════════════

    /**
     * 发放一次性 challenge（TTL 默认 60s）。
     *
     * 客户端拿到 challenge 后参与请求签名，服务端首次校验即消费 —— 抓包重放直接失效。
     */
    @GetMapping("/challenge")
    public Map<String, Object> challenge(@RequestParam(required = false) String hwid,
                                         HttpServletRequest request) {
        return challengeService.issue(hwid, clientIp(request));
    }

    /**
     * 证书 pin 上报（客户端接入 TLS 后调用）。
     *
     * body: { "session_id"?, "pin_set_hash":"…", "cert_spki":"…", "result":"ok|unpinned|chain_fail" }
     * 服务端只记录 + 异常时写风控，不改变授权结果。
     */
    @PostMapping("/pin-report")
    public Map<String, Object> pinReport(@RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        Long userId = null;
        String sessionId = str(body.get("session_id"));
        if (sessionId != null && !sessionId.isBlank()) {
            ClientSession s = authService.requireSession(sessionId, null, ip(request));
            userId = s.getUserId();
        }
        return deviceService.reportPin(
                userId,
                str(body.get("pin_set_hash")),
                str(body.get("cert_spki")),
                str(body.get("result")),
                ip(request));
    }

    /**
     * 信任分上报（客户端分散校验的结果）。
     *
     * body: { "session_id":"…", "score":80, "missing":["pin"], "items":{"resp_sig":true} }
     * 返回：{ ok, min_score, features:{aimbot,esp,map} } —— 服务端按分下发功能开关。
     */
    @PostMapping("/trust-report")
    public Map<String, Object> trustReport(@RequestBody Map<String, Object> body,
                                           HttpServletRequest request) {
        int score = 0;
        Object raw = body.get("score");
        if (raw != null) {
            try {
                score = Integer.parseInt(String.valueOf(raw).trim());
            } catch (NumberFormatException ignored) {
                score = 0;
            }
        }
        return trustService.report(
                str(body.get("session_id")),
                score,
                body.get("missing"),
                body.get("items"),
                ip(request));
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
                ip(request),
                request.getHeader("User-Agent"));
    }

    @PostMapping("/trial")
    public Map<String, Object> trial(@RequestBody Map<String, Object> body,
                                    HttpServletRequest request) {
        return authService.trial(str(body.get("username")), str(body.get("password")),
                str(body.get("hwid")), ip(request), components(body));
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body,
                                     HttpServletRequest request) {
        return authService.login(
                str(body.get("username")),
                str(body.get("password")),
                str(body.get("hwid")),
                clientIp(request),
                request.getHeader("User-Agent"),
                components(body), "1".equals(str(body.get("profile_lease_v"))),
                str(body.get("device_pubkey")));
    }

    @PostMapping("/heartbeat")
    public Map<String, Object> heartbeat(@RequestBody Map<String, Object> body,
                                         HttpServletRequest request) {
        return authService.heartbeat(
                str(body.get("session_id")),
                str(body.get("hwid")),
                clientIp(request),
                str(body.get("v")), "1".equals(str(body.get("profile_lease_v"))));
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
                ip(request));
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
        String ip = ip(request);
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
        String ip = ip(request);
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
                                       @RequestParam(required = false) String v,
                                       HttpServletRequest request) {
        Map<String, Object> out = metaService.version(soft, v);
        // 客户端 exe 的 SHA-256 与当前发布包完全一致 → 已经是最新，即使 exe 内嵌版本号
        // 没跟上（发布时漏改 kClientVersion）。否则客户端会把同一个包当作强制更新
        // 反复下载/替换（进度 100% 后重启再下载），表现为更新卡住。
        String clientSha = request == null ? null : request.getHeader("X-Np-Client-Sha256");
        Object latestSha = out.get("sha256");
        if (clientSha != null && latestSha != null
                && clientSha.trim().equalsIgnoreCase(String.valueOf(latestSha).trim())) {
            if (v != null && !v.isBlank()) out.put("latest", v);
            out.put("force_update", false);
            out.put("update_available", false);
        }
        return out;
    }

    @GetMapping("/bulletin")
    public Map<String, Object> bulletin() {
        return metaService.bulletin();
    }
}
