-- 2026-12-17 客户端运行库完整性策略 + 上报（可在后台在线改，客户端启动/心跳时拉取）
-- 策略：每个运行库文件一行；mode=report 只上报，mode=enforce 且 allow_unknown=0 时客户端拒绝加载。
-- 默认：leechcore.dll 允许用户替换（allow_unknown=1，仅上报），其余文件同样先 report。
CREATE TABLE IF NOT EXISTS client_integrity_policy (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  file_name VARCHAR(128) NOT NULL,
  mode VARCHAR(16) NOT NULL DEFAULT 'report',
  allow_unknown TINYINT NOT NULL DEFAULT 1,
  hashes TEXT NULL,
  note VARCHAR(255) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  updated_by VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_integrity_policy_file (file_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_integrity_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NULL,
  session_id VARCHAR(128) NULL,
  hwid VARCHAR(128) NULL,
  file_name VARCHAR(128) NOT NULL,
  found_hash VARCHAR(64) NULL,
  kind VARCHAR(32) NOT NULL,
  detail VARCHAR(512) NULL,
  proof_ok TINYINT NOT NULL DEFAULT 1,
  ip VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  KEY idx_integrity_log_user (user_id, created_at),
  KEY idx_integrity_log_file (file_name, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
