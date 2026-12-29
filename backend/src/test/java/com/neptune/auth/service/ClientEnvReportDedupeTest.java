package com.neptune.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neptune.auth.domain.entity.ClientEnvReport;
import com.neptune.auth.domain.entity.ClientSession;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.mapper.ClientEnvReportMapper;
import com.neptune.auth.mapper.ClientEnvRuleMapper;
import com.neptune.auth.mapper.ClientEnvWhitelistMapper;
import com.neptune.auth.mapper.ClientSessionMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.SystemSettingMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientEnvReportDedupeTest {

    /** 登录上报与心跳首轮上报并发到达时，同一份证据只能落一条记录。 */
    @Test
    void concurrentSameReportIsInsertedOnlyOnce() throws Exception {
        ClientEnvRuleMapper ruleMapper = mock(ClientEnvRuleMapper.class);
        ClientEnvReportMapper reportMapper = mock(ClientEnvReportMapper.class);
        ClientEnvWhitelistMapper whitelistMapper = mock(ClientEnvWhitelistMapper.class);
        ClientSessionMapper sessionMapper = mock(ClientSessionMapper.class);
        ClientUserMapper userMapper = mock(ClientUserMapper.class);
        SystemSettingMapper settingMapper = mock(SystemSettingMapper.class);
        ClientSecurityService security = mock(ClientSecurityService.class);
        AdminConfigService adminConfig = mock(AdminConfigService.class);
        ApiSignService signService = mock(ApiSignService.class);
        ClientReleaseService releaseService = mock(ClientReleaseService.class);

        ClientSession session = new ClientSession();
        session.setId(1L);
        session.setUserId(12L);
        session.setUsername("u");
        session.setHwid("hw");
        when(security.findBySessionId("sid")).thenReturn(session);
        when(signService.verifySessionProof(anyString(), anyString(), anyString(), anyString(), eq("env")))
                .thenReturn(true);
        when(signService.sha256Hex(any(byte[].class))).thenReturn("a".repeat(64));
        when(whitelistMapper.selectCount(any())).thenReturn(0L);
        ClientUser user = new ClientUser();
        user.setId(12L);
        user.setStatus("active");
        user.setEnabled(1);
        when(userMapper.selectById(12L)).thenReturn(user);

        AtomicInteger inserted = new AtomicInteger();
        when(reportMapper.selectCount(any())).thenAnswer(inv -> {
            Thread.sleep(120);
            return (long) inserted.get();
        });
        when(reportMapper.insert(any(ClientEnvReport.class))).thenAnswer(inv -> {
            inserted.incrementAndGet();
            return 1;
        });

        PlatformTransactionManager tx = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        ClientEnvGuardService svc = new ClientEnvGuardService(ruleMapper, reportMapper, whitelistMapper,
                sessionMapper, userMapper, settingMapper, security, adminConfig, signService,
                releaseService, new ObjectMapper(), tx);

        String items = "[{\"kind\":\"exe_name\",\"name\":\"x64dbg.exe\",\"path\":\"C:\\\\tools\\\\x64dbg.exe\"}]";
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Map<String, Object>>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return svc.report("sid", "hw", items, "[]", null, "proof", "1.2.3.4");
            }));
        }
        start.countDown();
        int recorded = 0;
        int duplicates = 0;
        for (Future<Map<String, Object>> f : futures) {
            Map<String, Object> r = f.get(5, TimeUnit.SECONDS);
            recorded += (Integer) r.get("recorded");
            duplicates += (Integer) r.get("duplicates");
        }
        pool.shutdownNow();

        assertEquals(1, inserted.get());
        assertEquals(1, recorded);
        assertEquals(1, duplicates);
    }
}
