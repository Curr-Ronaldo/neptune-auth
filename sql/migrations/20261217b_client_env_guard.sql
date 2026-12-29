-- 2026-12-17 客户端环境检测（调试器/逆向/抓包等破解环境）：规则 + 上报证据 + 白名单
-- 规则表在线可改；客户端启动/心跳拉取 GET /api/v1/client/env-policy，命中 POST /api/v1/client/env-report。
-- 命中即封账号（只改 client_user，不动卡密）；白名单按 hwid 跳过扫描；auto_delete 控制是否允许客户端删除命中文件。
CREATE TABLE IF NOT EXISTS client_env_rule (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  match_type VARCHAR(24) NOT NULL,
  pattern VARCHAR(128) NOT NULL,
  label VARCHAR(128) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  auto_delete TINYINT NOT NULL DEFAULT 0,
  note VARCHAR(255) NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_env_rule_type_pattern (match_type, pattern)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_env_report (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NULL,
  session_id VARCHAR(128) NULL,
  username VARCHAR(64) NULL,
  hwid VARCHAR(128) NULL,
  ip VARCHAR(64) NULL,
  items MEDIUMTEXT NULL,
  items_sha CHAR(64) NULL,
  hit_count INT NOT NULL DEFAULT 0,
  banned TINYINT NOT NULL DEFAULT 0,
  whitelisted TINYINT NOT NULL DEFAULT 0,
  proof_ok TINYINT NOT NULL DEFAULT 1,
  self_sha256 CHAR(64) NULL,
  delete_receipt MEDIUMTEXT NULL,
  created_at DATETIME(6) NOT NULL,
  KEY idx_env_report_user (user_id, created_at),
  KEY idx_env_report_hwid (hwid, created_at),
  KEY idx_env_report_sha (user_id, hwid, items_sha, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_env_whitelist (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  hwid VARCHAR(128) NOT NULL,
  note VARCHAR(255) NULL,
  created_by VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_env_whitelist_hwid (hwid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 最近一次环境上报时间（空 items 心跳也刷新；缺报检测用）
ALTER TABLE client_session ADD COLUMN env_report_at DATETIME(6) NULL;
