package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.config.AuthInterceptor;
import com.neptune.auth.domain.entity.Agent;
import com.neptune.auth.domain.entity.AgentCard;
import com.neptune.auth.domain.entity.AgentCardType;
import com.neptune.auth.domain.entity.AgentExtendDetail;
import com.neptune.auth.domain.entity.AgentExtendLog;
import com.neptune.auth.domain.entity.ClientUser;
import com.neptune.auth.domain.entity.PlatformPricingLog;
import com.neptune.auth.mapper.AgentCardMapper;
import com.neptune.auth.mapper.AgentCardTypeMapper;
import com.neptune.auth.mapper.AgentExtendDetailMapper;
import com.neptune.auth.mapper.AgentExtendLogMapper;
import com.neptune.auth.mapper.AgentGenerateBatchMapper;
import com.neptune.auth.mapper.AgentLedgerMapper;
import com.neptune.auth.mapper.AgentMapper;
import com.neptune.auth.mapper.AgentRechargeCodeMapper;
import com.neptune.auth.mapper.AgentRedeemOrderMapper;
import com.neptune.auth.mapper.ClientBanMapper;
import com.neptune.auth.mapper.ClientUserMapper;
import com.neptune.auth.mapper.PlatformPricingLogMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LoginGuardBypassPreventionTest {

    private static final long OWNER = 7L;
    private static final long USER = 11L;
    private static final String LOCK_MESSAGE = "请通过所属代理登录频率解封接口恢复";

    private final AgentCardMapper cards = mock(AgentCardMapper.class);
    private final AgentMapper agents = mock(AgentMapper.class);
    private final AgentCardTypeMapper types = mock(AgentCardTypeMapper.class);
    private final AgentLedgerMapper ledger = mock(AgentLedgerMapper.class);
    private final AgentGenerateBatchMapper batches = mock(AgentGenerateBatchMapper.class);
    private final PlatformPricingLogMapper prices = mock(PlatformPricingLogMapper.class);
    private final PricingScopeService pricingScope = mock(PricingScopeService.class);
    private final AgentExtendLogMapper extendLogs = mock(AgentExtendLogMapper.class);
    private final AgentExtendDetailMapper extendDetails = mock(AgentExtendDetailMapper.class);
    private final CardService adminBilling = mock(CardService.class);
    private final ClientUserMapper users = mock(ClientUserMapper.class);
    private final ClientBanMapper bans = mock(ClientBanMapper.class);
    private final AgentRedeemOrderMapper orders = mock(AgentRedeemOrderMapper.class);
    private final LogService logs = mock(LogService.class);
    private final ClientLoginGuardService guard = mock(ClientLoginGuardService.class);
    private final AgentPermissionService cardPermissions = mock(AgentPermissionService.class);
    private final ClientCardLogService cardLogs = mock(ClientCardLogService.class);

    private final AdminCardService admin = new AdminCardService(cards, agents, extendLogs, extendDetails, adminBilling);
    private final CardService billing = new CardService(agents, types, cards, batches, ledger, logs, prices, pricingScope, guard, cardPermissions, users);
    private final AdminUserService adminUsers = new AdminUserService(users, cards, types, agents, bans, mock(ClientMetaService.class));
    private final CardTypeMachineLockService machineLock = mock(CardTypeMachineLockService.class);
    private final RedeemService redeem = new RedeemService(cards, types, orders, logs, cardLogs, machineLock, 1);
    private final ClientRechargeService recharge = new ClientRechargeService(cards, types, orders, users, cardLogs, logs, machineLock);

    @BeforeAll
    static void initTableInfo() {
        for (Class<?> entity : List.of(AgentCard.class, Agent.class, ClientUser.class,
                AgentCardType.class, PlatformPricingLog.class, AgentExtendLog.class, AgentExtendDetail.class)) {
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        }
    }

    private static AgentCard card(long id, String status, boolean locked) {
        AgentCard c = new AgentCard();
        c.setId(id);
        c.setAgentId(OWNER);
        c.setUserId(USER);
        c.setCode("TEST-CARD-" + id);
        c.setCardTypeId(1L);
        c.setStatus(status);
        c.setLoginGuardLocked(locked ? 1 : 0);
        c.setLoginGuardReason(locked ? "登录频率超过限制" : null);
        c.setLoginGuardBy(locked ? "login-frequency" : null);
        c.setDisabledBy(locked ? "login-frequency" : null);
        c.setMachineCode("HWID");
        c.setDurationDays(5);
        c.setUnitPrice(BigDecimal.ONE);
        c.setActivatedTime(LocalDateTime.now().minusDays(1));
        c.setExpireTime(LocalDateTime.now().plusDays(4));
        c.setRedeemedCount(3);
        return c;
    }

    private static ClientUser user() {
        ClientUser u = new ClientUser();
        u.setId(USER);
        u.setUsername("client-user");
        u.setStatus("banned");
        u.setEnabled(0);
        return u;
    }

    private void stubOwner() {
        Agent a = new Agent();
        a.setId(OWNER);
        a.setUsername("owner");
        a.setBalance(new BigDecimal("1000.00"));
        a.setDiscount(BigDecimal.ONE);
        when(agents.selectById(OWNER)).thenReturn(a);
        when(agents.selectOne(any())).thenReturn(a);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void assertLockedSingleRead() {
        ArgumentCaptor<Wrapper<AgentCard>> query = ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(cards).selectOne(query.capture());
        assertTrue(query.getValue().getSqlSegment().endsWith("FOR UPDATE"));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void assertLockedListRead() {
        ArgumentCaptor<Wrapper<AgentCard>> query = ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(cards).selectList(query.capture());
        assertTrue(query.getValue().getSqlSegment().endsWith("FOR UPDATE"));
    }

    private void assertNoCardMutation() {
        verify(cards, never()).updateById(any(AgentCard.class));
        verify(cards, never()).deleteById(anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"enable", "superadmin-enable", "disable", "void", "extend", "unbind", "transfer"})
    void adminSingleCardOperationsKeepDedicatedLockEvenWhenStatusDrifts(String action) {
        AgentCard c = card(1L, "activated", true);
        when(cards.selectOne(any())).thenReturn(c);

        BusinessException error = assertThrows(BusinessException.class, () -> {
            switch (action) {
                case "enable" -> admin.enable(1L);
                case "superadmin-enable" -> admin.enable(1L, 99L, "superadmin");
                case "disable" -> admin.disable(1L, "manual", 99L);
                case "void" -> admin.voidCard(1L, "manual");
                case "extend" -> admin.extendOne(1L, 1, "manual");
                case "unbind" -> admin.unbind(1L);
                case "transfer" -> admin.transfer(1L, 8L);
                default -> throw new AssertionError(action);
            }
        });

        assertEquals(LOCK_MESSAGE, error.getMessage());
        assertEquals(1, c.getLoginGuardLocked());
        assertEquals("登录频率超过限制", c.getLoginGuardReason());
        assertEquals("login-frequency", c.getLoginGuardBy());
        assertEquals("activated", c.getStatus());
        assertNoCardMutation();
        assertLockedSingleRead();
        verifyNoInteractions(agents, extendLogs, extendDetails, adminBilling);
    }

    @ParameterizedTest
    @ValueSource(strings = {"enable", "disable", "void", "delete"})
    void adminBatchRejectsMixedLockedSelectionBeforeAnyWrite(String action) {
        AgentCard normal = card(1L, "activated", false);
        when(cards.selectList(any())).thenReturn(List.of(normal, card(2L, "disabled", true)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> admin.batch(List.of(1L, 2L), action, "manual", 99L, "superadmin"));

        assertEquals(LOCK_MESSAGE, error.getMessage());
        assertEquals("activated", normal.getStatus());
        assertNoCardMutation();
        assertLockedListRead();
        verifyNoInteractions(adminBilling, agents);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "legacy"})
    void ordinaryAndLegacyAdminEnableHaveNoSuperadminRecoveryAuthority(String actor) {
        AgentCard c = card(1L, "disabled", false);
        c.setDisabledBy("agent");
        c.setDisabledByAgentId(OWNER);
        when(cards.selectOne(any())).thenReturn(c);

        assertThrows(BusinessException.class, () -> {
            if ("legacy".equals(actor)) admin.enable(1L);
            else admin.enable(1L, 99L, actor);
        });

        assertEquals("disabled", c.getStatus());
        assertNoCardMutation();
    }

    @Test
    void superadminCanRestoreManualCardAndAdminDisableRecordsActor() {
        AgentCard c = card(1L, "activated", false);
        when(cards.selectOne(any())).thenReturn(c);

        admin.disable(1L, "manual reason", 99L);
        assertEquals(99L, c.getDisabledByAdminId());
        assertEquals("admin", c.getDisabledBy());
        admin.enable(1L, 99L, "superadmin");

        assertEquals("activated", c.getStatus());
        assertNull(c.getDisabledByAdminId());
        assertNull(c.getDisabledByAgentId());
        assertEquals(0, c.getLoginGuardLocked());
    }

    @Test
    void adminBulkExtensionRejectsLockedCardsBeforeLoggingOrWriting() {
        when(cards.selectList(any())).thenReturn(List.of(card(1L, "disabled", true)));

        assertThrows(BusinessException.class, () -> admin.executeExtend(
                "all", null, "days", 1, null, null, "reason", 99L, "admin", true));

        assertNoCardMutation();
        assertLockedListRead();
        verifyNoInteractions(extendLogs, extendDetails);
    }

    @Test
    void adminExtensionRevertLocksAndRejectsAutoLockedCard() {
        AgentExtendLog log = new AgentExtendLog();
        log.setBatchNo("EXT-TEST");
        log.setReverted(0);
        log.setReversible(1);
        log.setCreateTime(LocalDateTime.now());
        AgentExtendDetail detail = new AgentExtendDetail();
        detail.setCardId(1L);
        when(extendLogs.selectOne(any())).thenReturn(log);
        when(extendDetails.selectList(any())).thenReturn(List.of(detail));
        when(cards.selectOne(any())).thenReturn(card(1L, "disabled", true));

        assertThrows(BusinessException.class, () -> admin.revertExtend("EXT-TEST"));

        assertNoCardMutation();
        assertLockedSingleRead();
        verify(extendLogs, never()).updateById(any(AgentExtendLog.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void adminUserStateChangeIgnoresCardLockAndKeepsCardsUntouched(boolean banned) {
        ClientUser u = user();
        when(users.selectOne(any())).thenReturn(u);
        when(users.selectById(USER)).thenReturn(u);
        if (!banned) when(cards.selectList(any())).thenReturn(List.of());

        adminUsers.setBanned(USER, banned, "manual", "2030-01-01T00:00:00");

        // 账号封禁/解封只动账号：账号维度与卡密维度已解耦，卡密锁不再阻断账号操作
        assertEquals(banned ? "banned" : "active", u.getStatus());
        assertEquals(Integer.valueOf(banned ? 0 : 1), u.getEnabled());
        verify(users).updateById(any(ClientUser.class));
        assertNoCardMutation();
        if (banned) {
            verify(cards, never()).selectList(any());
        } else {
            // 解封只查一次「随账号封禁被禁用的历史卡」，不会因卡密锁抛错
            verify(cards).selectList(any());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"state", "expiry", "extend"})
    void adminUserEditsDoNotReactivateLockedCards(String change) {
        ClientUser u = user();
        when(users.selectById(USER)).thenReturn(u);
        when(users.selectOne(any())).thenReturn(u);
        when(cards.selectList(any())).thenReturn(List.of(card(1L, "expired", true)));

        assertThrows(BusinessException.class, () -> {
            switch (change) {
                case "state" -> adminUsers.update(USER, null, null, null, "active");
                case "expiry" -> adminUsers.update(USER, null, null, "2030-01-01T00:00:00", null);
                case "extend" -> adminUsers.extend(USER, 1, "manual");
                default -> throw new AssertionError(change);
            }
        });

        assertEquals("banned", u.getStatus());
        verify(users, never()).updateById(any(ClientUser.class));
        assertNoCardMutation();
        assertLockedListRead();
    }

    @ParameterizedTest
    @ValueSource(strings = {"enable", "disable", "delete"})
    void agentBatchAutoLockCheckPrecedesCardMutationAndFinance(String action) {
        stubOwner();
        when(cards.selectList(any())).thenReturn(List.of(card(1L, "unused", false), card(2L, "disabled", true)));

        BusinessException error = assertThrows(BusinessException.class,
                () -> billing.batchAction(OWNER, List.of(1L, 2L), action));

        assertEquals(LOCK_MESSAGE, error.getMessage());
        assertNoCardMutation();
        assertLockedListRead();
        verify(agents, never()).updateById(any(Agent.class));
        verifyNoInteractions(ledger, logs, prices, pricingScope);
    }

    @ParameterizedTest
    @ValueSource(strings = {"upper", "admin", "system", "legacy"})
    void ownerBatchCannotRestoreUpperOrUnknownManualBan(String source) {
        stubOwner();
        AgentCard c = card(1L, "disabled", false);
        c.setDisabledBy("upper".equals(source) || "legacy".equals(source) ? "agent" : source);
        c.setDisabledByAgentId("upper".equals(source) ? 3L : null);
        when(cards.selectList(any())).thenReturn(List.of(c));

        assertThrows(BusinessException.class, () -> billing.batchAction(OWNER, List.of(1L), "enable"));

        assertEquals("disabled", c.getStatus());
        assertNoCardMutation();
        verifyNoInteractions(ledger, logs, prices, pricingScope);
    }

    @Test
    void ownManualDisableRecordsActorAndNormalPaidRecoveryStillWorks() {
        stubOwner();
        AgentCard c = card(1L, "activated", false);
        when(cards.selectList(any())).thenReturn(List.of(c));

        billing.batchAction(OWNER, List.of(1L), "disable");
        assertEquals("disabled", c.getStatus());
        assertEquals("agent", c.getDisabledBy());
        assertEquals(OWNER, c.getDisabledByAgentId());
        Map<String, Object> result = billing.batchAction(OWNER, List.of(1L), "enable");

        assertEquals("activated", c.getStatus());
        assertNull(c.getDisabledByAgentId());
        assertTrue(((BigDecimal) result.get("resume_cost")).signum() > 0);
        assertEquals(0, c.getLoginGuardLocked());
    }

    @ParameterizedTest
    @ValueSource(strings = {"unused", "activated", "expired", "disabled"})
    void redeemRejectsDedicatedLockRegardlessOfStatusBeforeSideEffects(String status) {
        AgentCard c = card(1L, status, true);
        when(cards.selectOne(any())).thenReturn(c);

        BusinessException error = assertThrows(BusinessException.class,
                () -> redeem.verify(c.getCode(), "HWID", "127.0.0.1"));

        assertEquals(LOCK_MESSAGE, error.getMessage());
        assertEquals(3, c.getRedeemedCount());
        assertNoCardMutation();
        assertLockedSingleRead();
        verifyNoInteractions(types, orders, cardLogs, logs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unused", "activated", "expired", "disabled"})
    void rechargeRejectsDedicatedLockBeforeOrdersUserCreditOrLogs(String status) {
        AgentCard c = card(1L, status, true);
        when(cards.selectOne(any())).thenReturn(c);

        BusinessException error = assertThrows(BusinessException.class,
                () -> recharge.recharge(user(), c.getCode(), "HWID", "127.0.0.1"));

        assertEquals(LOCK_MESSAGE, error.getMessage());
        assertEquals(3, c.getRedeemedCount());
        assertNoCardMutation();
        assertLockedSingleRead();
        verifyNoInteractions(types, orders, users, cardLogs, logs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unlock-login-guard", "unban"})
    void dedicatedRecoveryRoutesRequireEnablePermissionBeforeGenericCardsBranch(String route) {
        TokenService tokens = mock(TokenService.class);
        AgentPermissionService permissions = mock(AgentPermissionService.class);
        Agent agent = new Agent();
        agent.setId(OWNER);
        agent.setEnabled(1);
        agent.setMustChangePwd(0);
        when(agents.selectById(OWNER)).thenReturn(agent);
        when(tokens.verify("token")).thenReturn(new TokenService.Payload(OWNER, "owner"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/agent/cards/1/" + route);
        request.addHeader("Authorization", "Bearer token");
        AuthInterceptor interceptor = new AuthInterceptor(tokens, permissions, agents,
                mock(AgentLoginGuardService.class));

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()));

        verify(permissions).require(eq(OWNER), eq("cards:enable"), anyString());
        verify(permissions, never()).require(eq(OWNER), eq("cards:disable"), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "legacy"})
    void ordinaryAndLegacyAdminBatchCannotRestoreManualBan(String actor) {
        AgentCard c = card(1L, "disabled", false);
        c.setDisabledBy("admin");
        when(cards.selectList(any())).thenReturn(List.of(c));

        assertThrows(BusinessException.class, () -> {
            if ("legacy".equals(actor)) admin.batch(List.of(1L), "enable", null);
            else admin.batch(List.of(1L), "enable", null, 99L, actor);
        });

        assertEquals("disabled", c.getStatus());
        assertNoCardMutation();
        assertLockedListRead();
    }

    @Test
    void userUnbanRestoresAccountOnlyAndLeavesManualCardBan() {
        ClientUser u = user();
        AgentCard c = card(1L, "disabled", false);
        c.setDisabledBy("agent");
        c.setDisabledByAgentId(3L);
        when(users.selectById(USER)).thenReturn(u);
        when(users.selectOne(any())).thenReturn(u);
        // 手动/代理封的卡不会进入「随账号封禁被禁用」这条 SQL 的查询结果
        when(cards.selectList(any())).thenReturn(List.of());

        Map<String, Object> out = adminUsers.setBanned(USER, false, null, null);

        // 账号解封只恢复账号；代理/管理员单独封的卡不会被顺带解封
        assertEquals("active", u.getStatus());
        assertEquals(Integer.valueOf(1), u.getEnabled());
        assertEquals(0, out.get("affected_cards"));
        assertEquals("disabled", c.getStatus());
        assertEquals(3L, c.getDisabledByAgentId());
        assertNoCardMutation();
    }

    @ParameterizedTest
    @ValueSource(strings = {"agent", "admin"})
    @SuppressWarnings({"unchecked", "rawtypes"})
    void cardListingsExposeDedicatedLockWithDisabledCompatibleStatus(String view) {
        AgentCard c = card(1L, "activated", true);
        Page<AgentCard> page = new Page<>(1, 10);
        page.setRecords(List.of(c));
        page.setTotal(1L);
        when(cards.selectPage(any(Page.class), any())).thenReturn(page);
        when(types.selectList(any())).thenReturn(List.of());
        when(agents.selectList(any())).thenReturn(List.of());
        Map<String, Object> result;
        if ("agent".equals(view)) {
            result = billing.listCards(OWNER, 1, 10, null, null, null);
        } else {
            AdminQueryService query = new AdminQueryService(agents, cards, types, batches, orders,
                    mock(AgentRechargeCodeMapper.class), users);
            result = query.cards(1, 10, null, null, null, null, null, null, null);
        }

        Map<String, Object> row = ((List<Map<String, Object>>) result.get("items")).get(0);
        assertEquals("disabled", row.get("status"));
        assertEquals(1, row.get("login_guard_locked"));
        assertEquals(c.getLoginGuardReason(), row.get("login_guard_reason"));
        assertEquals(c.getLoginGuardBy(), row.get("login_guard_by"));
        assertEquals("login-frequency", row.get("disabled_by"));
        if ("admin".equals(view)) assertEquals(false, row.get("alive"));
        assertNoCardMutation();
    }

    @ParameterizedTest
    @ValueSource(strings = {"enable", "disable", "delete"})
    void freeManualBanCannotEnterOldFinancialBatch(String action) {
        stubOwner();
        AgentCard c = card(1L, "disabled", false);
        c.setActivatedTime(null);
        c.setDisabledBy("agent-ban");
        c.setDisabledByAgentId(3L);
        when(cards.selectList(any())).thenReturn(List.of(c));

        assertThrows(BusinessException.class, () -> billing.batchAction(OWNER, List.of(1L), action));

        assertEquals("agent-ban", c.getDisabledBy());
        assertEquals(3L, c.getDisabledByAgentId());
        assertNoCardMutation();
        verifyNoInteractions(ledger, prices, pricingScope, logs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"single", "batch"})
    void evenSuperadminUsesDedicatedUnbanForFreeAgentBan(String operation) {
        AgentCard c = card(1L, "disabled", false);
        c.setDisabledBy("agent-ban");
        c.setDisabledByAgentId(3L);
        when(cards.selectOne(any())).thenReturn(c);
        when(cards.selectList(any())).thenReturn(List.of(c));

        assertThrows(BusinessException.class, () -> {
            if ("single".equals(operation)) admin.enable(1L, 99L, "superadmin");
            else admin.batch(List.of(1L), "enable", null, 99L, "superadmin");
        });

        assertEquals("agent-ban", c.getDisabledBy());
        assertEquals(3L, c.getDisabledByAgentId());
        assertNoCardMutation();
        verifyNoInteractions(adminBilling);
    }

    @ParameterizedTest
    @ValueSource(strings = {"self", "line", "target", "outside"})
    @SuppressWarnings({"unchecked", "rawtypes"})
    void cardListScopeUsesSelfAndDescendantsAndRejectsOutsideTarget(String scope) {
        Agent owner = new Agent(); owner.setId(OWNER); owner.setUsername("owner");
        Agent child = new Agent(); child.setId(8L); child.setParentId(OWNER); child.setUsername("child");
        Agent grandchild = new Agent(); grandchild.setId(9L); grandchild.setParentId(8L); grandchild.setUsername("grandchild");
        Agent outside = new Agent(); outside.setId(10L); outside.setUsername("outside");
        when(agents.selectList(any())).thenReturn(List.of(grandchild, child, outside, owner));
        when(guard.isSelfOrAncestor(OWNER, 8L)).thenReturn(true);
        when(guard.isSelfOrAncestor(OWNER, 10L)).thenReturn(false);
        Page<AgentCard> page = new Page<>(1, 10);
        page.setRecords(List.of());
        when(cards.selectPage(any(Page.class), any())).thenReturn(page);
        when(types.selectList(any())).thenReturn(List.of());
        Long target = Map.of("target", 8L, "outside", 10L).get(scope);
        String requestedScope = "line".equals(scope) ? "line" : "self";
        if ("outside".equals(scope)) {
            assertThrows(BusinessException.class, () -> billing.listCards(OWNER, 1, 10, null, null,
                    null, null, null, null, requestedScope, target));
            verify(cards, never()).selectPage(any(Page.class), any());
            return;
        }

        billing.listCards(OWNER, 1, 10, null, null, null, null, null, null, requestedScope, target);

        ArgumentCaptor<Wrapper<AgentCard>> query = ArgumentCaptor.forClass((Class) Wrapper.class);
        verify(cards).selectPage(any(Page.class), query.capture());
        assertTrue(query.getValue().getSqlSegment().contains("agent_id IN"));
        var params = ((com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?>) query.getValue())
                .getParamNameValuePairs();
        java.util.Set<Object> actual = new java.util.HashSet<>(params.values());
        java.util.Set<Long> expected = "line".equals(scope) ? java.util.Set.of(OWNER, 8L, 9L)
                : "target".equals(scope) ? java.util.Set.of(8L) : java.util.Set.of(OWNER);
        assertEquals(expected, actual);
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "enable", "disable", "both"})
    @SuppressWarnings({"unchecked", "rawtypes"})
    void listActionFlagsRequireAclAsWellAsCardLineAuthority(String granted) {
        AgentCard locked = card(1L, "disabled", true);
        AgentCard active = card(2L, "activated", false);
        Page<AgentCard> page = new Page<>(1, 10);
        page.setRecords(List.of(locked, active));
        page.setTotal(2L);
        when(cards.selectPage(any(Page.class), any())).thenReturn(page);
        when(agents.selectList(any())).thenReturn(List.of());
        when(types.selectList(any())).thenReturn(List.of());
        when(guard.canUnlock(OWNER, locked)).thenReturn(true);
        when(guard.isSelfOrAncestor(OWNER, OWNER)).thenReturn(true);
        boolean allowEnable = "enable".equals(granted) || "both".equals(granted);
        boolean allowDisable = "disable".equals(granted) || "both".equals(granted);
        when(cardPermissions.has(OWNER, "cards:enable")).thenReturn(allowEnable);
        when(cardPermissions.has(OWNER, "cards:disable")).thenReturn(allowDisable);

        Map<String, Object> result = billing.listCards(OWNER, 1, 10, null, null, null);

        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("items");
        assertEquals(allowEnable, rows.get(0).get("can_unlock"));
        assertEquals(false, rows.get(0).get("can_disable"));
        assertEquals(false, rows.get(1).get("can_unlock"));
        assertEquals(allowDisable, rows.get(1).get("can_disable"));
        verify(cardPermissions).has(OWNER, "cards:enable");
        verify(cardPermissions).has(OWNER, "cards:disable");
        assertNoCardMutation();
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void adminUserLocksUserBeforeCardsWithSelectIdForUpdate() {
        ClientUser u = user();
        when(users.selectOne(any())).thenReturn(u);
        when(users.selectById(USER)).thenReturn(u);
        when(cards.selectList(any())).thenReturn(List.of());

        adminUsers.setBanned(USER, false, null, null);

        var order = org.mockito.Mockito.inOrder(users, cards);
        ArgumentCaptor<Wrapper<ClientUser>> userQuery = ArgumentCaptor.forClass((Class) Wrapper.class);
        order.verify(users).selectOne(userQuery.capture());
        order.verify(users).selectById(USER);
        order.verify(cards).selectList(any());
        assertTrue(userQuery.getValue().getSqlSegment().endsWith("FOR UPDATE"));
        assertEquals("id", userQuery.getValue().getSqlSelect());
    }

    @Test
    void cardLockingEntryPointsHaveTransactions() throws Exception {
        assertNotNull(AdminCardService.class.getMethod("disable", Long.class, String.class, Long.class).getAnnotation(Transactional.class));
        assertNotNull(AdminCardService.class.getMethod("enable", Long.class, Long.class, String.class).getAnnotation(Transactional.class));
        assertNotNull(AdminCardService.class.getMethod("batch", List.class, String.class, String.class, Long.class, String.class).getAnnotation(Transactional.class));
        assertNotNull(AdminUserService.class.getMethod("setBanned", Long.class, boolean.class, String.class, String.class).getAnnotation(Transactional.class));
        assertNotNull(CardService.class.getMethod("batchAction", Long.class, List.class, String.class).getAnnotation(Transactional.class));
        assertNotNull(RedeemService.class.getMethod("verify", String.class, String.class, String.class).getAnnotation(Transactional.class));
        assertNotNull(ClientRechargeService.class.getMethod("recharge", ClientUser.class, String.class, String.class, String.class).getAnnotation(Transactional.class));
    }
}