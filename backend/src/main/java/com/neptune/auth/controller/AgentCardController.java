package com.neptune.auth.controller;

import com.neptune.auth.common.ClientIpUtils;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.service.CardService;
import com.neptune.auth.service.CardTypeService;
import com.neptune.auth.service.AgentPermissionService;
import com.neptune.auth.service.ClientUnbindService;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 卡密与卡密类型接口（代理商侧）。
 *
 * GET  /api/v1/agent/card-types                卡密类型列表
 * POST /api/v1/agent/card-types                新增卡密类型（自建天数）
 * POST /api/v1/agent/generate                  生成卡密
 * GET  /api/v1/agent/cards                     我的卡密
 * GET  /api/v1/agent/generate-batches          生成批次
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentCardController {

    private final CardService cardService;
    private final CardTypeService cardTypeService;
    private final ClientUnbindService unbindService;
    private final ClientLoginGuardService loginGuard;
    private final AgentPermissionService permService;

    public AgentCardController(CardService cardService, CardTypeService cardTypeService,
                               ClientUnbindService unbindService, ClientLoginGuardService loginGuard,
                               AgentPermissionService permService) {
        this.cardService = cardService;
        this.cardTypeService = cardTypeService;
        this.unbindService = unbindService;
        this.loginGuard = loginGuard;
        this.permService = permService;
    }

    @PostMapping("/cards/{id}/unlock-login-guard")
    public Map<String, Object> unlockLoginGuard(@PathVariable Long id, HttpServletRequest request) {
        return loginGuard.unlockByAgent(id, agentId(request));
    }

    @PostMapping("/cards/{id}/ban")
    public Map<String, Object> banCard(@PathVariable Long id,
                                     @RequestBody(required = false) Map<String, Object> body,
                                     HttpServletRequest request) {
        return loginGuard.banByAgent(id, agentId(request), body == null ? null : str(body.get("reason")));
    }

    @PostMapping("/cards/{id}/unban")
    public Map<String, Object> unbanCard(@PathVariable Long id, HttpServletRequest request) {
        return loginGuard.unbanByAgent(id, agentId(request));
    }

    /**
     * 代理解绑（免费）：把自己名下卡绑定的机器释放掉。
     *
     * 与客户端自助解绑的区别：不扣授权时长、不受解绑配额限制 —— 这就是"联系上级代理免费解绑"。
     */
    @PostMapping("/cards/{id}/unbind")
    public Map<String, Object> unbindCard(@PathVariable Long id,
                                          @RequestParam(required = false) String client_ip,
                                          HttpServletRequest request) {
        String ip = ClientIpUtils.toIpv4(client_ip);
        if (ip == null) ip = ClientIpUtils.ipv4(request);
        return unbindService.unbindByAgent(id, agentId(request), agentName(request), ip);
    }

    private static Long agentId(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_ID);
        if (v == null) {
            throw new BusinessException("未登录", 401);
        }
        return (Long) v;
    }

    private static String agentName(HttpServletRequest request) {
        Object v = request.getAttribute(AuthInterceptor.ATTR_AGENT_NAME);
        return v == null ? null : String.valueOf(v);
    }

    // ── 卡密类型 ────────────────────────────────────────────────────────────

    @GetMapping("/card-types")
    public Map<String, Object> cardTypes(HttpServletRequest request) {
        Long aid = agentId(request);
        // 没有卡密类型权限的代理不再报错，改用平台卡型（只读），保证仍能制卡
        return cardTypeService.list(aid, permService.hasAny(aid, "cardTypes"));
    }

    @PostMapping("/card-types")
    public Map<String, Object> createCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        Long aid = agentId(request);
        String name = str(body.get("name"));
        String prefix = str(body.get("prefix"));
        Integer days = intVal(body.get("duration_days"));
        Integer hours = intVal(body.get("duration_hours"));
        BigDecimal pointsPerDay = decVal(body.get("points_per_day"));
        BigDecimal unitPrice = decVal(body.get("unit_price"));
        String remark = str(body.get("remark"));
        Object en = body.get("enabled");
        boolean enabled = en == null || (en instanceof Boolean b ? b : !"0".equals(String.valueOf(en)) && !"false".equals(String.valueOf(en)));
        Object opm = body.get("once_per_machine");
        boolean oncePerMachine = opm != null
                && (opm instanceof Boolean b ? b : !"0".equals(String.valueOf(opm)) && !"false".equals(String.valueOf(opm)));
        return cardTypeService.create(aid, name, prefix, days, hours, pointsPerDay, unitPrice, remark, enabled, oncePerMachine);
    }

    // ── 生成卡密 ────────────────────────────────────────────────────────────

    @PostMapping("/card-types/toggle")
    public Map<String, Object> toggleCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        Long aid = agentId(request);
        Long id = longVal(body.get("id"));
        if (id == null) {
            throw new BusinessException("缺少 id");
        }
        Object raw = body.get("enabled");
        boolean enabled = raw instanceof Boolean b ? b : longVal(raw) != null && longVal(raw) == 1L;
        return cardTypeService.toggle(aid, id, enabled);
    }

    /**
     * POST /api/v1/agent/card-types/update
     * 修改自己创建的卡密类型（平台公共类型不可改）
     */
    @PostMapping("/card-types/update")
    public Map<String, Object> updateCardType(@RequestBody Map<String, Object> body,
                                              HttpServletRequest request) {
        Long aid = agentId(request);
        Long id = longVal(body.get("id"));
        if (id == null) {
            throw new BusinessException("缺少 id");
        }
        Boolean enabled = null;
        Object en = body.get("enabled");
        if (en != null) {
            enabled = en instanceof Boolean b ? b : !"0".equals(String.valueOf(en)) && !"false".equals(String.valueOf(en));
        }
        Boolean oncePerMachine = null;
        Object opm = body.get("once_per_machine");
        if (opm != null) {
            oncePerMachine = opm instanceof Boolean b ? b : !"0".equals(String.valueOf(opm)) && !"false".equals(String.valueOf(opm));
        }
        return cardTypeService.update(
                aid,
                id,
                str(body.get("name")),
                str(body.get("prefix")),
                intVal(body.get("duration_days")),
                intVal(body.get("duration_hours")),
                decVal(body.get("points_per_day")),
                decVal(body.get("unit_price")),
                str(body.get("remark")),
                enabled,
                oncePerMachine);
    }

    @PostMapping("/generate")
    public Map<String, Object> generate(@RequestBody Map<String, Object> body,
                                        HttpServletRequest request) {
        Long aid = agentId(request);
        Long typeId = longVal(body.get("card_type_id"));
        Integer count = intVal(body.get("count"));
        if (typeId == null || count == null) {
            throw new BusinessException("缺少 card_type_id 或 count");
        }
        String remark = str(body.get("remark"));
        return cardService.generate(aid, typeId, count, remark);
    }

    // ── 卡密列表 ────────────────────────────────────────────────────────────

    @GetMapping("/cards")
    public Map<String, Object> cards(@RequestParam(defaultValue = "1") int page,
                                     @RequestParam(name = "page_size", defaultValue = "10") int pageSize,
                                     @RequestParam(name = "card_type_id", required = false) Long typeId,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String keyword,
                                     @RequestParam(name = "batch_id", required = false) String batchId,
                                     @RequestParam(name = "created_from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
                                     @RequestParam(name = "created_to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
                                     @RequestParam(defaultValue = "self") String scope,
                                     @RequestParam(name = "agent_id", required = false) Long targetAgentId,
                                     HttpServletRequest request) {
        return cardService.listCards(agentId(request), page, pageSize, typeId, status, keyword, batchId, createdFrom, createdTo, scope, targetAgentId);
    }

    // ── 批次列表 ────────────────────────────────────────────────────────────

    @GetMapping("/generate-batches")
    public Map<String, Object> batches(@RequestParam(defaultValue = "1") int page,
                                       @RequestParam(name = "page_size", defaultValue = "10") int pageSize,
                                       @RequestParam(required = false) Integer days,
                                       @RequestParam(name = "card_type_id", required = false) String cardTypeId,
                                       @RequestParam(name = "batch_id", required = false) String batchId,
                                       HttpServletRequest request) {
        Long aid = agentId(request);
        Long typeId = cardTypeId == null || cardTypeId.isBlank() ? null : longVal(cardTypeId);
        return cardService.listBatches(aid, page, pageSize, days, typeId, batchId);
    }

    // ── 批量操作 ────────────────────────────────────────────────────────────

    /**
     * POST /api/v1/agent/cards/batch-action
     * {"ids":[1,2,3], "action":"disable" | "enable" | "delete"}
     */
    @PostMapping("/cards/batch-action")
    public Map<String, Object> batchAction(@RequestBody Map<String, Object> body,
                                           HttpServletRequest request) {
        Long aid = agentId(request);
        String action = str(body.get("action"));
        if (action == null || action.isBlank()) {
            throw new BusinessException("缺少 action");
        }
        List<Long> ids = new ArrayList<>();
        Object raw = body.get("ids");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                Long v = longVal(o);
                if (v != null) ids.add(v);
            }
        }
        return cardService.batchAction(aid, ids, action);
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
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

    private static Long longVal(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal decVal(Object o) {
        if (o == null) return null;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
