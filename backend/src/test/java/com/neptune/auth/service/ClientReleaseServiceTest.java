package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.mapper.ClientReleaseMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 强制更新互斥：同一渠道只允许一个版本带 force_update=1。
 *
 * <p>回归场景（线上踩过的）：1.0.4 设了强制 → 上传 1.0.5 后 1.0.4 变已下线但标记还留着
 * → 再把 1.0.5 设强制，1.0.4 必须自动取消。
 */
class ClientReleaseServiceTest {

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 解析字段名要用实体元数据，单测里手动初始化一次
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ClientRelease.class);
    }

    private static ClientRelease row(long id, String version, String channel, int force, int status) {
        ClientRelease r = new ClientRelease();
        r.setId(id);
        r.setVersion(version);
        r.setChannel(channel);
        r.setForceUpdate(force);
        r.setStatus(status);
        r.setDeleted(0);
        return r;
    }

    private static Map<String, Object> params(Wrapper<ClientRelease> wrapper) {
        return ((AbstractWrapper<?, ?, ?>) wrapper).getParamNameValuePairs();
    }

    @Test
    void settingForceOnNewVersionClearsOlderVersion() {
        ClientReleaseMapper mapper = mock(ClientReleaseMapper.class);
        ClientReleaseService svc = new ClientReleaseService(mapper, mock(ReleaseChannelService.class));

        when(mapper.selectById(2L)).thenReturn(row(2L, "1.0.5", "gitee", 0, 1));

        svc.setForceUpdate(2L, 1);

        // 1.0.5 自己置为强制
        ArgumentCaptor<ClientRelease> patch = ArgumentCaptor.forClass(ClientRelease.class);
        verify(mapper).updateById(patch.capture());
        assertEquals(1, patch.getValue().getForceUpdate());

        // 1.0.4 的强制被清成 0：一条 UPDATE，条件 = 同渠道 + force_update=1 + 排除自己
        ArgumentCaptor<ClientRelease> clear = ArgumentCaptor.forClass(ClientRelease.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<ClientRelease>> where = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(clear.capture(), where.capture());
        assertEquals(0, clear.getValue().getForceUpdate());

        String sql = where.getValue().getSqlSegment();
        Map<String, Object> values = params(where.getValue());
        assertTrue(values.containsValue("gitee"), "限定同渠道：" + sql);
        assertTrue(values.containsValue(1), "只清 force_update=1 的行：" + sql);
        assertTrue(values.containsValue(2L), "排除刚设为强制的这条：" + sql);
    }

    @Test
    void turningForceOffLeavesOtherRowsAlone() {
        ClientReleaseMapper mapper = mock(ClientReleaseMapper.class);
        ClientReleaseService svc = new ClientReleaseService(mapper, mock(ReleaseChannelService.class));

        when(mapper.selectById(2L)).thenReturn(row(2L, "1.0.5", "gitee", 1, 1));

        svc.setForceUpdate(2L, 0);

        verify(mapper).updateById(any(ClientRelease.class));
        verify(mapper, never()).update(any(ClientRelease.class), any());
    }

    @Test
    void publishOfForcedVersionAlsoClearsOthers() {
        ClientReleaseMapper mapper = mock(ClientReleaseMapper.class);
        ClientReleaseService svc = new ClientReleaseService(mapper, mock(ReleaseChannelService.class));

        when(mapper.selectById(1L)).thenReturn(row(1L, "1.0.4", "gitee", 1, 2));
        when(mapper.selectList(any())).thenReturn(List.of());

        svc.setCurrent(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<ClientRelease>> where = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(any(ClientRelease.class), where.capture());
        String sql = where.getValue().getSqlSegment();   // 惰性生成，先取 SQL 才会有参数表
        assertTrue(params(where.getValue()).containsValue("gitee"), sql);
    }
}
