-- Additive upgrade; application startup applies the same upgrade automatically.
SET NAMES utf8mb4;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='disabled_by_agent_id')=0, 'ALTER TABLE agent_card ADD COLUMN disabled_by_agent_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='disabled_by_admin_id')=0, 'ALTER TABLE agent_card ADD COLUMN disabled_by_admin_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_locked')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_locked TINYINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_reason')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_reason VARCHAR(255) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_by')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_by VARCHAR(32) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_reset_at')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_reset_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS client_trial_grant (
hwid VARCHAR(128) NOT NULL PRIMARY KEY,
user_id BIGINT NOT NULL UNIQUE,
expire_at DATETIME(6) NOT NULL,
created_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS client_login_guard_event (
id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
user_id BIGINT NOT NULL,
card_id BIGINT NOT NULL,
logged_at DATETIME(6) NOT NULL,
KEY idx_guard_card_time(card_id,logged_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_login_guard_lock (
user_id BIGINT NOT NULL,
card_id BIGINT NOT NULL,
created_at DATETIME(6) NOT NULL,
PRIMARY KEY(user_id,card_id),
KEY idx_guard_lock_card(card_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_login_guard_audit (
id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
card_id BIGINT NOT NULL,
user_id BIGINT NULL,
action VARCHAR(32) NOT NULL,
actor VARCHAR(80) NOT NULL,
reason VARCHAR(255) NULL,
created_at DATETIME(6) NOT NULL,
KEY idx_guard_audit_card(card_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_setting(k,v,label) VALUES('auth_trial_enabled','false','启用设备一次性试用') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_trial_minutes','30','试用时长（分钟，1-1440）') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_login_guard_enabled','false','启用每小时登录频率封卡') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_login_guard_max_per_hour','10','每张卡滚动一小时最大登录次数（1-10000）') ON DUPLICATE KEY UPDATE k=VALUES(k);
