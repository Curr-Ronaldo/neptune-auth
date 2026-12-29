package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentPermission;
import com.neptune.auth.mapper.AgentPermissionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 代理权限：目录定义、读取、保存、接口校验。
 *
 * 语义：
 *   没有任何行            → 未配置，默认全部允许（存量代理不受影响）
 *   有行且含 __none__     → 显式无权限
 *   有若干具体 key        → 白名单
 */
@Service
public class AgentPermissionService {

    private static final Logger log = LoggerFactory.getLogger(AgentPermissionService.class);
    /** 保存空集合时的哨兵：存在即表示"显式无权限" */
    public static final String NONE_MARKER = "__none__";

    private final AgentPermissionMapper mapper;

    public AgentPermissionService(AgentPermissionMapper mapper) {
        this.mapper = mapper;
    }

    // ══ 目录（与前端抽屉一一对应，key 同时用于接口校验）════════════════

    public List<Map<String, Object>> catalog() {
        return List.of(
                group("概览", "dashboard", "grid", pages(
                        page("数据概览", "dashboard", "数据看板与趋势", acts(act("查看", "view")))
                )),
                group("卡密管理", "cards", "ticket", pages(
                        page("生成卡密", "generate", "按卡种批量制卡并扣余额",
                                acts(act("查看", "view"), act("生成", "create"))),
                        page("我的卡密", "cards", "卡密列表与导出",
                                acts(act("查看", "view"), act("导出", "export"),
                                        act("作废", "disable"), act("启用", "enable"))),
                        page("卡密类型", "cardTypes", "卡种与价格配置",
                                acts(act("查看", "view"), act("新增", "create"),
                                        act("编辑", "edit"), act("启停", "toggle"))),
                        page("生成批次", "batches", "批次记录与单据",
                                acts(act("查看", "view"), act("导出", "export"))),
                        page("领取记录", "redeemOrders", "终端领取与绑定轨迹",
                                acts(act("查看", "view"), act("导出", "export")))
                )),
                group("代理管理", "agent", "tree", pages(
                        page("下级代理", "subAgents", "发展下级、调价、划拨与启停",
                                acts(act("查看", "view"), act("新增", "create"), act("调价", "price"),
                                        act("划拨", "transfer"), act("改上限", "limits"),
                                        act("重置密码", "resetPwd"), act("启停", "toggle"),
                                        act("解冻", "unlock")))
                )),
                group("资金与日志", "funds", "wallet", pages(
                        page("账户充值", "recharge", "充值码兑换余额",
                                acts(act("查看", "view"), act("兑换", "create"))),
                        page("代理流水", "ledger", "本人及下级代理流水与对账",
                                acts(act("查看", "view"), act("导出", "export"))),
                        page("操作日志", "logs", "代理侧操作审计",
                                acts(act("查看", "view")))
                ))
        );
    }

    /** 目录里所有合法 key（含页面级和操作级） */
    public Set<String> allKeys() {
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> g : catalog()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> pages = (List<Map<String, Object>>) g.get("pages");
            for (Map<String, Object> p : pages) {
                String pk = String.valueOf(p.get("key"));
                keys.add(pk + ":view");
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> acts = (List<Map<String, Object>>) p.get("actions");
                for (Map<String, Object> a : acts) {
                    keys.add(pk + ":" + a.get("key"));
                }
            }
        }
        return keys;
    }

    // ══ 读取 / 保存 ═══════════════════════════════════════════════

    /** 已授予的 key；未配置返回全部（兼容存量代理） */
    public List<String> granted(Long agentId) {
        List<AgentPermission> rows = rows(agentId);
        if (rows.isEmpty()) {
            return new ArrayList<>(allKeys());
        }
        List<String> out = new ArrayList<>();
        for (AgentPermission r : rows) {
            if (NONE_MARKER.equals(r.getPermKey())) {
                continue;
            }
            out.add(r.getPermKey());
        }
        return out;
    }

    /** 是否"未配置"（UI 上提示：当前为默认全部） */
    public boolean isDefault(Long agentId) {
        return rows(agentId).isEmpty();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> save(Long agentId, List<String> perms, String operator) {
        if (agentId == null) {
            throw new BusinessException("缺少代理 ID");
        }
        Set<String> valid = allKeys();
        Set<String> clean = new LinkedHashSet<>();
        if (perms != null) {
            for (String p : perms) {
                if (p == null || p.isBlank()) {
                    continue;
                }
                String k = p.trim();
                if (valid.contains(k)) {
                    clean.add(k);
                } else {
                    log.debug("忽略未知权限 key: {}", k);
                }
            }
        }

        mapper.delete(new LambdaQueryWrapper<AgentPermission>().eq(AgentPermission::getAgentId, agentId));
        LocalDateTime now = LocalDateTime.now();
        if (clean.isEmpty()) {
            // 显式无权限：写哨兵，避免"空行 = 默认全部"把权限又放开
            AgentPermission row = new AgentPermission();
            row.setAgentId(agentId);
            row.setPermKey(NONE_MARKER);
            row.setCreateBy(operator);
            row.setCreateTime(now);
            mapper.insert(row);
        } else {
            for (String k : clean) {
                AgentPermission row = new AgentPermission();
                row.setAgentId(agentId);
                row.setPermKey(k);
                row.setCreateBy(operator);
                row.setCreateTime(now);
                mapper.insert(row);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("saved", clean.isEmpty() ? 0 : clean.size());
        out.put("none", clean.isEmpty());
        return out;
    }

    /** 重置为"未配置"（默认全部允许） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reset(Long agentId) {
        mapper.delete(new LambdaQueryWrapper<AgentPermission>().eq(AgentPermission::getAgentId, agentId));
        return Map.of("ok", true, "reset", true);
    }

    // ══ 接口校验 ═══════════════════════════════════════════════════

    /**
     * 判断某代理是否有某个权限。
     *
     * 未配置 → 放行（兼容）；显式无权限 → 全拒；白名单 → 精确匹配。
     */
    public boolean has(Long agentId, String permKey) {
        List<AgentPermission> rows = rows(agentId);
        if (rows.isEmpty()) {
            return true;
        }
        for (AgentPermission r : rows) {
            if (NONE_MARKER.equals(r.getPermKey())) {
                return false;
            }
            if (permKey != null && permKey.equals(r.getPermKey())) {
                return true;
            }
        }
        return false;
    }

    public void require(Long agentId, String permKey, String message) {
        if (!has(agentId, permKey)) {
            throw new BusinessException(message == null ? "无该操作权限" : message, 403);
        }
    }

    /**
     * 某页面是否拿到任意一个操作权限（如 cardTypes:view / cardTypes:edit）。
     * 未配置 → true；显式无权限 → false。
     */
    public boolean hasAny(Long agentId, String pageKey) {
        List<AgentPermission> rows = rows(agentId);
        if (rows.isEmpty()) {
            return true;
        }
        String prefix = pageKey + ":";
        for (AgentPermission r : rows) {
            if (NONE_MARKER.equals(r.getPermKey())) {
                return false;
            }
            if (r.getPermKey() != null && r.getPermKey().startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private List<AgentPermission> rows(Long agentId) {
        if (agentId == null) {
            return List.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<AgentPermission>()
                .eq(AgentPermission::getAgentId, agentId));
    }

    // ══ 目录构造小工具 ═════════════════════════════════════════════

    private static Map<String, Object> group(String name, String key, String icon,
                                             List<Map<String, Object>> pages) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("key", key);
        m.put("icon", icon);
        m.put("pages", pages);
        return m;
    }

    private static List<Map<String, Object>> pages(Map<String, Object>... items) {
        return List.of(items);
    }

    private static Map<String, Object> page(String name, String key, String desc,
                                            List<Map<String, Object>> actions) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("key", key);
        m.put("desc", desc);
        m.put("actions", actions);
        return m;
    }

    private static List<Map<String, Object>> acts(Map<String, Object>... items) {
        return List.of(items);
    }

    private static Map<String, Object> act(String name, String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("key", key);
        return m;
    }
}
