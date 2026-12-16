package com.neptune.auth.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ClientAccessSchemaInitializerTest {
    @Test void repeatableUpgradeBackfillsOnlyProvableManualLocksAndPreservesSettings() {
        JdbcDataSource ds=new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:manual_upgrade_"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        // H2 uses SCHEMA() for information_schema ownership and has no MySQL engine/collation options.
        JdbcTemplate jdbc=new JdbcTemplate(ds) {
            @Override public void execute(String sql) {
                super.execute(sql.replaceAll("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4(?: COLLATE=utf8mb4_0900_ai_ci)?", ""));
            }
            @Override public <T> T queryForObject(String sql,Class<T> type,Object... args) {
                return super.queryForObject(sql.replace("table_schema=DATABASE()","table_schema=SCHEMA()"),type,args);
            }
        };
        jdbc.execute("CREATE TABLE client_user(id BIGINT PRIMARY KEY,machine_code VARCHAR(128),deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE agent_card(id BIGINT PRIMARY KEY,user_id BIGINT,machine_code VARCHAR(128),status VARCHAR(32),disabled_by VARCHAR(32),deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE system_setting(k VARCHAR(128) PRIMARY KEY,v VARCHAR(255),label VARCHAR(255))");
        ClientAccessSchemaInitializer init=new ClientAccessSchemaInitializer(jdbc, new ObjectMapper());
        init.run(null);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=SCHEMA() AND table_name='agent_login_failure_guard'",Integer.class));
        jdbc.update("UPDATE system_setting SET v='true' WHERE k='auth_trial_enabled'");
        jdbc.update("INSERT INTO client_user(id,machine_code,deleted) VALUES(1,'NEW-HWID',0),(2,'LEGACY',0),(3,'LEGACY',0),(4,'OTHER',0),(5,'DELETED',1)");
        jdbc.update("INSERT INTO agent_card(id,user_id,machine_code,status,disabled_by,deleted,login_guard_locked) VALUES "+
            "(11,1,'OLD-HWID','disabled','agent-ban',0,0),"+
            "(12,NULL,'LEGACY','disabled','agent-ban',0,0),"+
            "(13,NULL,'ALREADY-DETACHED','disabled','agent-ban',0,0),"+
            "(14,4,'OTHER','disabled','login-frequency',0,1),"+
            "(15,4,'OTHER','disabled','agent-ban',1,0),"+
            "(16,4,'OTHER','disabled','admin',0,0),"+
            "(17,4,'OTHER','activated','agent-ban',0,0),"+
            "(18,5,'DELETED','disabled','agent-ban',0,0),"+
            "(19,4,'OTHER','disabled','agent-ban',0,1)");
        init.run(null);
        var first=jdbc.queryForList("SELECT user_id,card_id,created_at FROM client_manual_card_lock ORDER BY card_id,user_id");
        assertEquals(3,first.size());
        assertEquals(1L,first.get(0).get("user_id"));assertEquals(11L,first.get(0).get("card_id"));
        assertEquals(2L,first.get(1).get("user_id"));assertEquals(12L,first.get(1).get("card_id"));
        assertEquals(3L,first.get(2).get("user_id"));assertEquals(12L,first.get(2).get("card_id"));
        init.run(null);
        assertEquals(first,jdbc.queryForList("SELECT user_id,card_id,created_at FROM client_manual_card_lock ORDER BY card_id,user_id"));
        assertEquals("true",jdbc.queryForObject("SELECT v FROM system_setting WHERE k='auth_trial_enabled'",String.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM client_login_guard_lock",Integer.class));
        jdbc.update("UPDATE agent_card SET status='activated',disabled_by=NULL WHERE id=12");
        jdbc.update("DELETE FROM client_manual_card_lock WHERE card_id=12");
        init.run(null);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM client_manual_card_lock",Integer.class));
    }
}
