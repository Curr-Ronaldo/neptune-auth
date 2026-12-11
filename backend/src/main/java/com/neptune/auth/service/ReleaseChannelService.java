package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.domain.entity.ReleaseChannel;
import com.neptune.auth.mapper.ClientReleaseMapper;
import com.neptune.auth.mapper.ReleaseChannelMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 发布渠道管理 + 「当前该用哪个渠道的哪个版本」的决策。
 *
 * <p>决策规则（客户端无感切换的核心）：
 * <ol>
 *   <li>渠道按 priority 升序（数字小的优先）</li>
 *   <li>只看 enabled=1 的渠道</li>
 *   <li>该渠道里取"已发布(status=1)且版本号最高"的一条</li>
 *   <li>第一个能给出记录的渠道就是客户端看到的版本</li>
 * </ol>
 * Gitee 挂了 → 后台把 gitee 渠道 enabled=0 → 自动落到下一个渠道。
 */
@Service
public class ReleaseChannelService {

    private final ReleaseChannelMapper channelMapper;
    private final ClientReleaseMapper releaseMapper;

    public ReleaseChannelService(ReleaseChannelMapper channelMapper, ClientReleaseMapper releaseMapper) {
        this.channelMapper = channelMapper;
        this.releaseMapper = releaseMapper;
    }

    public List<ReleaseChannel> enabledChannels() {
        return channelMapper.selectList(new LambdaQueryWrapper<ReleaseChannel>()
                .eq(ReleaseChannel::getEnabled, 1)
                .orderByAsc(ReleaseChannel::getPriority)
                .orderByAsc(ReleaseChannel::getId));
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ReleaseChannel c : channelMapper.selectList(new LambdaQueryWrapper<ReleaseChannel>()
                .orderByAsc(ReleaseChannel::getPriority)
                .orderByAsc(ReleaseChannel::getId))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("name", c.getName());
            m.put("priority", c.getPriority());
            m.put("enabled", c.getEnabled());
            m.put("remark", c.getRemark());
            ClientRelease cur = currentOf(c.getCode());
            m.put("current_version", cur == null ? null : cur.getVersion());
            m.put("current_url", cur == null ? null : cur.getDownloadUrl());
            m.put("current_time", cur == null || cur.getCreateTime() == null ? null : cur.getCreateTime());
            out.add(m);
        }
        return out;
    }

    public ReleaseChannel save(Map<String, Object> body) {
        String code = trim(body.get("code"));
        if (code == null || !code.matches("[a-zA-Z0-9_-]{2,32}")) {
            throw new BusinessException("渠道标识只能包含字母数字下划线短横，2~32 位");
        }
        String name = trim(body.get("name"));
        if (name == null) name = code;
        int priority = body.get("priority") == null ? 100 : Integer.parseInt(String.valueOf(body.get("priority")));
        int enabled = body.get("enabled") == null ? 1 : Integer.parseInt(String.valueOf(body.get("enabled")));

        Long id = body.get("id") == null ? null : Long.valueOf(String.valueOf(body.get("id")));
        ReleaseChannel c = id == null ? null : channelMapper.selectById(id);
        if (c == null) {
            Long dup = channelMapper.selectCount(new LambdaQueryWrapper<ReleaseChannel>()
                    .eq(ReleaseChannel::getCode, code));
            if (dup != null && dup > 0) {
                throw new BusinessException("渠道标识已存在：" + code);
            }
            c = new ReleaseChannel();
            c.setCode(code);
        }
        c.setName(name);
        c.setPriority(priority);
        c.setEnabled(enabled);
        c.setRemark(trim(body.get("remark")));
        if (c.getId() == null) {
            channelMapper.insert(c);
        } else {
            channelMapper.updateById(c);
        }
        return c;
    }

    public void toggle(Long id, boolean enabled) {
        ReleaseChannel c = channelMapper.selectById(id);
        if (c == null) {
            throw new BusinessException("渠道不存在");
        }
        c.setEnabled(enabled ? 1 : 0);
        channelMapper.updateById(c);
    }

    public void delete(Long id) {
        ReleaseChannel c = channelMapper.selectById(id);
        if (c == null) {
            throw new BusinessException("渠道不存在");
        }
        Long used = releaseMapper.selectCount(new LambdaQueryWrapper<ClientRelease>()
                .eq(ClientRelease::getChannel, c.getCode()));
        if (used != null && used > 0) {
            throw new BusinessException("该渠道下还有 " + used + " 个版本记录，先下线再删（或只停用）");
        }
        channelMapper.deleteById(id);
    }

    /** 某个渠道里已发布且版本号最高的一条 */
    public ClientRelease currentOf(String channelCode) {
        List<ClientRelease> rows = releaseMapper.selectList(new LambdaQueryWrapper<ClientRelease>()
                .eq(ClientRelease::getStatus, 1)
                .eq(ClientRelease::getChannel, channelCode));
        ClientRelease best = null;
        for (ClientRelease r : rows) {
            if (best == null || ClientReleaseService.compareVersion(r.getVersion(), best.getVersion()) > 0) {
                best = r;
            }
        }
        return best;
    }

    /** 客户端视角的当前版本：按渠道优先级取第一条可用记录 */
    public ClientRelease currentForClient() {
        for (ReleaseChannel c : enabledChannels()) {
            ClientRelease r = currentOf(c.getCode());
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static String trim(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
