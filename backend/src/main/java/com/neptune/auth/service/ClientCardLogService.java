package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.domain.entity.ClientCardLog;
import com.neptune.auth.mapper.ClientCardLogMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 卡密操作日志：登录、退出、充值、激活、解绑、封禁等全记录。
 *
 * 写入用独立事务，保证业务失败时日志仍留痕。
 */
@Service
public class ClientCardLogService {

    private final ClientCardLogMapper mapper;

    public ClientCardLogService(ClientCardLogMapper mapper) {
        this.mapper = mapper;
    }

    /** 记录一条 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(String action, String source, Long cardId, String cardCode,
                    Long userId, String username, String ip, String machineCode,
                    String mac, String region, String detail, boolean ok) {
        try {
            ClientCardLog l = new ClientCardLog();
            l.setAction(action);
            l.setSource(source);
            l.setCardId(cardId);
            l.setCardCode(cardCode);
            l.setUserId(userId);
            l.setUsername(username);
            l.setIp(ip);
            l.setMachineCode(machineCode);
            l.setMac(mac);
            l.setRegion(region);
            l.setDetail(detail);
            l.setResult(ok ? "ok" : "fail");
            mapper.insert(l);
        } catch (Exception ignored) {
            // 日志失败不阻断业务
        }
    }

    /**
     * 查询卡密日志。
     *
     * @param keyword 关键字（卡号 / IP / 机器码 / MAC / 地区）
     * @param cardCode 精确卡号
     * @param action  动作类型
     * @param source  来源（client / admin / system）
     * @param userId  只看某个账号
     * @param from    起始时间
     * @param to      结束时间
     */
    public Map<String, Object> list(int page, int pageSize, String keyword, String cardCode,
                                    String action, String source, Long userId,
                                    String from, String to, String result) {
        LambdaQueryWrapper<ClientCardLog> qw = new LambdaQueryWrapper<>();

        if (userId != null) {
            qw.eq(ClientCardLog::getUserId, userId);
        }
        if (cardCode != null && !cardCode.isBlank()) {
            qw.eq(ClientCardLog::getCardCode, cardCode.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(ClientCardLog::getCardCode, k)
                    .or().like(ClientCardLog::getIp, k)
                    .or().like(ClientCardLog::getMachineCode, k)
                    .or().like(ClientCardLog::getMac, k)
                    .or().like(ClientCardLog::getRegion, k)
                    .or().like(ClientCardLog::getUsername, k));
        }
        if (action != null && !action.isBlank() && !"all".equals(action)) {
            qw.eq(ClientCardLog::getAction, action);
        }
        if (source != null && !source.isBlank() && !"all".equals(source)) {
            qw.eq(ClientCardLog::getSource, source);
        }
        if (result != null && !result.isBlank() && !"all".equals(result)) {
            qw.eq(ClientCardLog::getResult, result);
        }
        if (from != null && !from.isBlank()) {
            qw.ge(ClientCardLog::getCreateTime, from.trim().replace('T', ' '));
        }
        if (to != null && !to.isBlank()) {
            qw.le(ClientCardLog::getCreateTime, to.trim().replace('T', ' '));
        }
        qw.orderByDesc(ClientCardLog::getId);

        var p = mapper.selectPage(new Page<>(page, pageSize), qw);

        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientCardLog l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("card_code", l.getCardCode());
            m.put("user_id", l.getUserId());
            m.put("username", l.getUsername());
            m.put("action", l.getAction());
            m.put("source", l.getSource());
            m.put("ip", l.getIp());
            m.put("machine_code", l.getMachineCode());
            m.put("mac", l.getMac());
            m.put("region", l.getRegion());
            m.put("detail", l.getDetail());
            m.put("result", l.getResult());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("pages", Math.max(1, (int) Math.ceil((double) p.getTotal() / pageSize)));
        return out;
    }

    /** 统计各动作条数（给页面顶部的类型下拉做数量提示） */
    public Map<String, Object> stats(Long userId) {
        LambdaQueryWrapper<ClientCardLog> qw = new LambdaQueryWrapper<>();
        if (userId != null) qw.eq(ClientCardLog::getUserId, userId);
        List<ClientCardLog> all = mapper.selectList(qw);

        Map<String, Integer> byAction = new LinkedHashMap<>();
        for (ClientCardLog l : all) {
            byAction.merge(l.getAction(), 1, Integer::sum);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", all.size());
        out.put("by_action", byAction);
        return out;
    }
}
