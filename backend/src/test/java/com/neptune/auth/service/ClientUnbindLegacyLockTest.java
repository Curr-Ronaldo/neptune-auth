package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.neptune.auth.common.ApiCodeException;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.*;
import com.neptune.auth.mapper.*;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClientUnbindLegacyLockTest {
    SqlSession session;
    ClientUserMapper users;
    AgentCardMapper cards;
    ClientAccessMapper access;
    ClientUnbindService unbind;
    ClientLoginGuardService guard;
    ClientUser user;
    AgentCard card;
    LocalDateTime paid;

    @BeforeEach void setUp() throws Exception {
        JdbcDataSource ds=new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:unbind_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        MybatisConfiguration config=new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("unbind-regression",new JdbcTransactionFactory(),ds));
        config.addMapper(ClientUserMapper.class);config.addMapper(AgentCardMapper.class);config.addMapper(ClientAccessMapper.class);
        try(Connection connection=ds.getConnection();Statement sql=connection.createStatement()) {
            sql.execute(table(ClientUser.class));sql.execute(table(AgentCard.class));
            sql.execute("CREATE TABLE client_login_guard_lock(user_id BIGINT,card_id BIGINT)");
            sql.execute("CREATE TABLE client_manual_card_lock(user_id BIGINT,card_id BIGINT,created_at TIMESTAMP,PRIMARY KEY(user_id,card_id))");
            sql.execute("CREATE TABLE client_login_guard_audit(id BIGINT AUTO_INCREMENT PRIMARY KEY,card_id BIGINT,user_id BIGINT,action VARCHAR(32),actor VARCHAR(80),reason VARCHAR(255),created_at TIMESTAMP)");
            sql.execute("CREATE TABLE client_session(user_id BIGINT,card_id BIGINT,kicked INT,kick_reason VARCHAR(255))");
        }
        session=new MybatisSqlSessionFactoryBuilder().build(config).openSession(true);
        users=session.getMapper(ClientUserMapper.class);cards=session.getMapper(AgentCardMapper.class);
        access=session.getMapper(ClientAccessMapper.class);
        ClientSecurityService security=mock(ClientSecurityService.class);
        SystemSettingMapper settings=mock(SystemSettingMapper.class);
        SystemSetting enabled=new SystemSetting();enabled.setKeyValue("1");
        SystemSetting noDeduction=new SystemSetting();noDeduction.setKeyValue("0");
        when(settings.selectOne(any())).thenReturn(enabled,noDeduction);
        unbind=new ClientUnbindService(users,cards,mock(ClientUnbindLogMapper.class),security,
            mock(ClientCardLogService.class),mock(ClientDeviceService.class),settings,-1,0,0);
        AgentMapper agents=mock(AgentMapper.class);Agent owner=new Agent();owner.setId(2L);owner.setParentId(1L);
        when(agents.selectById(2L)).thenReturn(owner);
        guard=new ClientLoginGuardService(access,cards,agents,mock(AgentPermissionService.class),mock(ClientAccessSettings.class),security);
        paid=LocalDateTime.now().withNano(0).plusDays(10);
        user=new ClientUser();user.setId(7L);user.setUsername("legacy-user");
        user.setPassword(new BCryptPasswordEncoder().encode("password"));user.setEnabled(1);user.setStatus("active");
        user.setMachineCode("DEVICE");user.setExpireTime(paid);users.insert(user);
        card=new AgentCard();card.setId(11L);card.setAgentId(2L);card.setMachineCode("DEVICE");
        card.setStatus("disabled");card.setDisabledBy("agent-ban");card.setDisabledByAgentId(1L);
        card.setDisabledReason("ancestor manual lock");card.setLoginGuardLocked(0);
        card.setActivatedTime(LocalDateTime.now().minusDays(1));card.setExpireTime(paid);
    }
    private static String table(Class<?> entity) {
        TableInfo table=TableInfoHelper.getTableInfo(entity);
        StringBuilder sql=new StringBuilder("CREATE TABLE ").append(table.getTableName()).append('(')
            .append(table.getKeyColumn()).append(" BIGINT PRIMARY KEY");
        table.getFieldList().forEach(field->{
            Class<?> type=field.getPropertyType();
            String dbType=type==LocalDateTime.class?"TIMESTAMP":type==BigDecimal.class?"DECIMAL(18,4)":
                Number.class.isAssignableFrom(type)||type.isPrimitive()?"BIGINT":"VARCHAR(2048)";
            sql.append(',').append(field.getColumn()).append(' ').append(dbType);
            if("deleted".equals(field.getColumn())) sql.append(" DEFAULT 0");
        });
        return sql.append(')').toString();
    }
    private Map<String,Object> release(String route) {
        return "agent".equals(route)?unbind.unbindByAgent(11L,2L,"child","127.0.0.1"):
            unbind.unbind("legacy-user","password","127.0.0.1");
    }
    @AfterEach void close(){if(session!=null)session.close();}

    @ParameterizedTest @ValueSource(strings={"agent","self"})
    void legacyManualLockCannotLoseItsOnlyHardwareAssociation(String route) throws Exception {
        card.setStatus("activated");card.setDisabledBy(null);card.setDisabledReason(null);cards.insert(card);
        guard.banByAgent(11L,1L,"ancestor manual lock");session.clearCache();
        assertEquals("ancestor manual lock",access.relatedManualDisabledReason(7L));
        assertEquals("card_disabled",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(7L)).getCode());
        assertEquals(true,release(route).get("ok"));
        session.clearCache();
        assertNull(cards.selectById(11L).getUserId());
        assertEquals(paid,users.selectById(7L).getExpireTime());
        assertEquals("card_disabled",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(7L)).getCode());
        ClientUser moved=users.selectById(7L);moved.setMachineCode("NEW-DEVICE");users.updateById(moved);session.clearCache();
        assertEquals("card_disabled",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(7L)).getCode());
        assertThrows(BusinessException.class,()->guard.unbanByAgent(11L,2L));
        guard.unbanByAgent(11L,1L);session.clearCache();
        try(Statement sql=session.getConnection().createStatement();var result=sql.executeQuery("SELECT COUNT(*) FROM client_manual_card_lock WHERE card_id=11")) {
            result.next();assertEquals(0,result.getInt(1));
        }
        assertDoesNotThrow(()->guard.requireUnlocked(7L));
    }
    @Test void legacyBanAnchorsAllMatchingAccountsAndAdminUnbanClearsOnlyManualMembership() throws Exception {
        ClientUser second=new ClientUser();second.setId(8L);second.setUsername("second-user");second.setMachineCode("DEVICE");
        second.setEnabled(1);second.setStatus("active");second.setExpireTime(paid);users.insert(second);
        card.setStatus("activated");card.setDisabledBy(null);card.setDisabledReason(null);cards.insert(card);
        guard.banByAgent(11L,1L,"ancestor manual lock");session.clearCache();
        try(Statement sql=session.getConnection().createStatement();var result=sql.executeQuery("SELECT COUNT(*) FROM client_manual_card_lock WHERE card_id=11")) {
            result.next();assertEquals(2,result.getInt(1));
        }
        second=users.selectById(8L);second.setMachineCode("SECOND-NEW-DEVICE");users.updateById(second);session.clearCache();
        assertEquals("card_disabled",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(8L)).getCode());
        assertThrows(BusinessException.class,()->guard.unbanByAdmin(11L,9L,"operator"));
        guard.unbanByAdmin(11L,9L,"superadmin");session.clearCache();
        try(Statement sql=session.getConnection().createStatement();var result=sql.executeQuery("SELECT COUNT(*) FROM client_manual_card_lock WHERE card_id=11")) {
            result.next();assertEquals(0,result.getInt(1));
        }
        assertEquals(0,access.userLockCount(7L));assertEquals(0,access.userLockCount(8L));
        assertDoesNotThrow(()->guard.requireUnlocked(7L));assertDoesNotThrow(()->guard.requireUnlocked(8L));
    }
    @ParameterizedTest @ValueSource(strings={"agent","self"})
    void linkedManualLockKeepsExistingUnbindBehaviorAndStillBlocksLogin(String route) {
        card.setUserId(7L);cards.insert(card);
        assertEquals(true,release(route).get("ok"));session.clearCache();
        assertEquals(7L,cards.selectById(11L).getUserId());
        assertEquals("card_disabled",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(7L)).getCode());
    }
    @ParameterizedTest @ValueSource(strings={"agent","self"})
    void linkedAutomaticLockKeepsExistingUnbindBehaviorAndStillBlocksLogin(String route) throws Exception {
        card.setUserId(7L);card.setLoginGuardLocked(1);card.setDisabledBy("login-frequency");cards.insert(card);
        try(Statement sql=session.getConnection().createStatement()){sql.execute("INSERT INTO client_login_guard_lock VALUES(7,11)");}
        assertEquals(true,release(route).get("ok"));session.clearCache();
        assertEquals("login_frequency_locked",assertThrows(ApiCodeException.class,()->guard.requireUnlocked(7L)).getCode());
    }
    @ParameterizedTest @ValueSource(strings={"agent","self"})
    void healthyLegacyCardRetainsExistingUnbindBehavior(String route) {
        card.setStatus("activated");card.setDisabledBy(null);card.setDisabledReason(null);cards.insert(card);
        assertEquals(true,release(route).get("ok"));session.clearCache();
        assertEquals(paid,users.selectById(7L).getExpireTime());
        assertDoesNotThrow(()->guard.requireUnlocked(7L));
    }
}
