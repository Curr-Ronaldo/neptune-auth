package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.ClientEnvReport;
import com.neptune.auth.domain.entity.ClientEnvRule;
import com.neptune.auth.domain.entity.ClientEnvWhitelist;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.domain.entity.SystemSetting;
import com.neptune.auth.mapper.ClientEnvReportMapper;
import com.neptune.auth.mapper.ClientEnvRuleMapper;
import com.neptune.auth.mapper.ClientEnvWhitelistMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 环境检测规则级白名单：只放过指定规则，其它规则照旧命中 */
@ExtendWith(MockitoExtension.class)
class ClientEnvGuardRuleWhitelistTest {

    @Mock ClientEnvRuleMapper ruleMapper;
    @Mock ClientEnvReportMapper reportMapper;
    @Mock ClientEnvWhitelistMapper whitelistMapper;
    @Mock ClientSessionMapper sessionMapper;
    @Mock ClientUserMapper userMapper;
    @Mock SystemSettingMapper settingMapper;
    @Mock ClientSecurityService security;
    @Mock AdminConfigService adminConfig;
    @Mock ApiSignService signService;
    @Mock ClientReleaseService releaseService;
    @Mock PlatformTransactionManager txManager;

    private ClientEnvGuardService service() {
        return new ClientEnvGuardService(ruleMapper, reportMapper, whitelistMapper, sessionMapper, userMapper,
                settingMapper, security, adminConfig, signService, releaseService, new com.fasterxml.jackson.databind.ObjectMapper(),
                txManager);
    }

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant asst = new MapperBuilderAssistant(cfg, "");
        for (Class<?> c : List.of(ClientEnvRule.class, ClientEnvWhitelist.class, ClientEnvReport.class,
                ClientSession.class, ClientUser.class, SystemSetting.class, AgentCard.class)) {
            TableInfoHelper.initTableInfo(asst, c);
        }
    }

    private static ClientEnvRule rule(long id, String type, String pattern) {
        ClientEnvRule r = new ClientEnvRule();
        r.setId(id);
        r.setMatchType(type);
        r.setPattern(pattern);
        r.setLabel(pattern);
        r.setEnabled(1);
        r.setAutoDelete(0);
        return r;
    }

    private static ClientEnvWhitelist wl(String hwid, String type, String pattern) {
        ClientEnvWhitelist w = new ClientEnvWhitelist();
        w.setHwid(hwid);
        w.setRuleType(type);
        w.setRulePattern(pattern);
        return w;
    }

    @Test
    void policyMarksOnlyWhitelistedRuleAsExempt() {
        when(ruleMapper.selectList(any())).thenReturn(List.of(
                rule(1, "exe_name", "cheatengine.exe"),
                rule(2, "exe_name", "x64dbg.exe")));
        when(whitelistMapper.selectList(any())).thenReturn(List.of(
                wl("HW-1", "exe_name", "cheatengine.exe")));
        when(whitelistMapper.selectCount(any())).thenReturn(0L);

        Map<String, Object> out = service().policyPayload("HW-1");
        String rules = String.valueOf(out.get("rules"));
        assertEquals(0, out.get("whitelisted"));
        assertEquals(1, out.get("exempt_count"));
        assertTrue(rules.contains("exe_name|cheatengine.exe|cheatengine.exe|1"), rules);
        assertTrue(rules.contains("exe_name|x64dbg.exe|x64dbg.exe|0"), rules);
    }

    @Test
    void reportSkipsExemptHitButKeepsEvidence() {
        ClientEnvGuardService svc = service();
        ClientSession s = new ClientSession();
        s.setId(9L);
        s.setUserId(7L);
        s.setUsername("tester");
        when(security.findBySessionId("SID")).thenReturn(s);
        when(signService.verifySessionProof(any(), any(), any(), any(), any())).thenReturn(true);
        when(signService.sha256Hex(any(byte[].class))).thenReturn("sha");
        when(whitelistMapper.selectCount(any())).thenReturn(0L);
        when(whitelistMapper.selectList(any())).thenReturn(List.of(
                wl("HW-1", "exe_name", "cheatengine.exe")));
        when(sessionMapper.updateById(any(ClientSession.class))).thenReturn(1);
        when(reportMapper.selectCount(any())).thenReturn(0L);
        when(reportMapper.insert(any(ClientEnvReport.class))).thenReturn(1);
        SystemSetting on = new SystemSetting();
        on.setKeyName(ClientEnvGuardService.KEY_AUTO_BAN);
        on.setKeyValue("1");
        when(settingMapper.selectOne(any())).thenReturn(on);
        TransactionStatus st = mock(TransactionStatus.class);
        when(txManager.getTransaction(any())).thenReturn(st);

        String items = "[{\"kind\":\"exe_name\",\"name\":\"cheatengine.exe\",\"path\":\"C:\\\\ce.exe\"}]";
        Map<String, Object> out = svc.report("SID", "HW-1", items, "[]", null, "proof", "1.2.3.4");

        assertEquals(1, out.get("exempt_hits"));
        assertEquals(0, out.get("banned"));
        // 服务端不再下发 self_delete：客户端自删由客户端内置集合独立完成
        assertNull(out.get("self_delete"));
        // 只被豁免的命中不封号
        verify(userMapper, never()).updateById(any(ClientUser.class));
    }

    @Test
    void reportBansWhenAnotherRuleStillHits() {
        ClientEnvGuardService svc = service();
        ClientSession s = new ClientSession();
        s.setId(9L);
        s.setUserId(7L);
        s.setUsername("tester");
        when(security.findBySessionId("SID")).thenReturn(s);
        when(signService.verifySessionProof(any(), any(), any(), any(), any())).thenReturn(true);
        when(signService.sha256Hex(any(byte[].class))).thenReturn("sha");
        when(whitelistMapper.selectCount(any())).thenReturn(0L);
        when(whitelistMapper.selectList(any())).thenReturn(List.of(
                wl("HW-1", "exe_name", "cheatengine.exe")));
        when(sessionMapper.updateById(any(ClientSession.class))).thenReturn(1);
        when(reportMapper.selectCount(any())).thenReturn(0L);
        when(reportMapper.insert(any(ClientEnvReport.class))).thenReturn(1);
        SystemSetting on = new SystemSetting();
        on.setKeyName(ClientEnvGuardService.KEY_AUTO_BAN);
        on.setKeyValue("1");
        when(settingMapper.selectOne(any())).thenReturn(on);
        TransactionStatus st = mock(TransactionStatus.class);
        when(txManager.getTransaction(any())).thenReturn(st);
        ClientUser u = new ClientUser();
        u.setId(7L);
        u.setStatus("active");
        u.setEnabled(1);
        when(userMapper.selectById(7L)).thenReturn(u);

        String items = "[{\"kind\":\"exe_name\",\"name\":\"cheatengine.exe\"},"
                + "{\"kind\":\"exe_name\",\"name\":\"x64dbg.exe\"}]";
        Map<String, Object> out = svc.report("SID", "HW-1", items, "[]", null, "proof", "1.2.3.4");

        assertEquals(1, out.get("exempt_hits"));
        assertEquals(1, out.get("banned"));
        assertEquals("banned", u.getStatus());
    }
}
