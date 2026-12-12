package com.neptune.auth.controller;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AdminAuthInterceptor;
import com.neptune.auth.service.ClientReleaseService;
import com.neptune.auth.service.ReleaseChannelService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 作者端「版本发布」。
 *
 * <pre>
 * 渠道：
 *   GET    /api/v1/admin/release-channels            列表（含每个渠道的当前版本）
 *   POST   /api/v1/admin/release-channels            新增/修改（id 为空则新增）
 *   POST   /api/v1/admin/release-channels/{id}/toggle  启用/停用（Gitee 挂了就停它）
 *   DELETE /api/v1/admin/release-channels/{id}       删除（渠道下还有版本则拒绝）
 *
 * 版本：
 *   GET    /api/v1/admin/releases?channel=           列表
 *   POST   /api/v1/admin/releases/register           按直链登记版本（服务端下载算 sha256）
 *   POST   /api/v1/admin/releases/{id}/publish       设为该渠道当前版本（回滚）
 *   POST   /api/v1/admin/releases/{id}/offline       下线
 *   DELETE /api/v1/admin/releases/{id}               删除记录
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminReleaseController {

    private final ClientReleaseService releaseService;
    private final ReleaseChannelService channelService;

    public AdminReleaseController(ClientReleaseService releaseService, ReleaseChannelService channelService) {
        this.releaseService = releaseService;
        this.channelService = channelService;
    }

    // ══ 渠道 ══════════════════════════════════════════════════════

    @GetMapping("/release-channels")
    public Map<String, Object> channels(HttpServletRequest request) {
        adminId(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", channelService.list());
        return out;
    }

    @PostMapping("/release-channels")
    public Map<String, Object> saveChannel(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        adminId(request);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", channelService.save(body));
        return out;
    }

    @PostMapping("/release-channels/{id}/toggle")
    public Map<String, Object> toggleChannel(@PathVariable Long id,
                                             @RequestBody(required = false) Map<String, Object> body,
                                             HttpServletRequest request) {
        adminId(request);
        boolean enabled = body == null || body.get("enabled") == null
                || "1".equals(String.valueOf(body.get("enabled")))
                || Boolean.TRUE.equals(body.get("enabled"));
        channelService.toggle(id, enabled);
        return Map.of("ok", true);
    }

    @DeleteMapping("/release-channels/{id}")
    public Map<String, Object> deleteChannel(@PathVariable Long id, HttpServletRequest request) {
        adminId(request);
        channelService.delete(id);
        return Map.of("ok", true);
    }

    // ══ 版本 ══════════════════════════════════════════════════════

    @GetMapping("/releases")
    public Map<String, Object> list(@RequestParam(defaultValue = "1") int page,
                                    @RequestParam(name = "page_size", defaultValue = "20") int pageSize,
                                    @RequestParam(required = false) String channel,
                                    HttpServletRequest request) {
        adminId(request);
        return releaseService.list(page, pageSize, channel);
    }

    @PostMapping("/releases/register")
    public Map<String, Object> register(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        Long id = adminId(request);
        String operator = adminName(request);
        Object item = releaseService.registerByUrl(
                String.valueOf(body.getOrDefault("version", "")),
                body.get("channel") == null ? null : String.valueOf(body.get("channel")),
                body.get("download_url") == null ? null : String.valueOf(body.get("download_url")),
                body.get("changelog") == null ? null : String.valueOf(body.get("changelog")),
                body.get("force_update") == null ? 0 : Integer.parseInt(String.valueOf(body.get("force_update"))),
                body.get("min_version") == null ? null : String.valueOf(body.get("min_version")),
                operator == null ? "admin-" + id : operator,
                body.get("sha256") == null ? null : String.valueOf(body.get("sha256")),
                body.get("file_size") == null ? null : Long.valueOf(String.valueOf(body.get("file_size"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("item", item);
        return out;
    }

    @PostMapping("/releases/{id}/publish")
    public Map<String, Object> publish(@PathVariable Long id, HttpServletRequest request) {
        adminId(request);
        releaseService.setCurrent(id);
        return Map.of("ok", true);
    }

    /** 切换「强制更新」：body {"force_update": 0|1} */
    @PostMapping("/releases/{id}/force-update")
    public Map<String, Object> forceUpdate(@PathVariable Long id,
                                           @RequestBody(required = false) Map<String, Object> body,
                                           HttpServletRequest request) {
        adminId(request);
        int value = body == null || body.get("force_update") == null
                ? 1 : Integer.parseInt(String.valueOf(body.get("force_update")));
        releaseService.setForceUpdate(id, value);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("force_update", value == 1 ? 1 : 0);
        return out;
    }

    @PostMapping("/releases/{id}/offline")
    public Map<String, Object> offline(@PathVariable Long id, HttpServletRequest request) {
        adminId(request);
        releaseService.offline(id);
        return Map.of("ok", true);
    }

    @DeleteMapping("/releases/{id}")
    public Map<String, Object> delete(@PathVariable Long id, HttpServletRequest request) {
        adminId(request);
        releaseService.delete(id);
        return Map.of("ok", true);
    }

    // ══ 内部 ══════════════════════════════════════════════════════

    private static Long adminId(HttpServletRequest request) {
        Object v = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return v instanceof Long l ? l : Long.valueOf(String.valueOf(v));
    }

    private static String adminName(HttpServletRequest request) {
        Object v = request.getAttribute(AdminAuthInterceptor.ATTR_ADMIN_NAME);
        return v == null ? null : String.valueOf(v);
    }
}
