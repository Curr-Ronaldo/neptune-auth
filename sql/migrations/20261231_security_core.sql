-- 安全硬化 · 初版表结构（防爆破 / 2FA / 登录日志）
-- 全部为新增表与新增配置，不改动任何现有字段。

-- ── 二次认证（TOTP）绑定 ─────────────────────────────────────
CREATE TABLE IF NOT EXISTS account_2fa (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    account_type   VARCHAR(16)  NOT NULL COMMENT 'agent / admin / developer / client',
    account_id     BIGINT       NOT NULL,
    secret_enc     VARCHAR(255) NOT NULL COMMENT 'AES-256-GCM 加密后的 TOTP secret',
    enabled        TINYINT      NOT NULL DEFAULT 0,
    last_used_step BIGINT       NOT NULL DEFAULT -1 COMMENT '已用于校验的 TOTP step，防重放',
    recovery_codes TEXT         NULL COMMENT '一次性恢复码 SHA-256 列表，换行分隔',
    created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_account (account_type, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号二次认证绑定';

-- ── 登录安全日志（安全审计，90 天清理）─────────────────────
CREATE TABLE IF NOT EXISTS security_login_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    account_type VARCHAR(16)  NOT NULL COMMENT 'agent / admin / client',
    username     VARCHAR(64)  NULL,
    ip           VARCHAR(64)  NULL,
    success      TINYINT      NOT NULL DEFAULT 0,
    reason       VARCHAR(255) NULL,
    user_agent   VARCHAR(255) NULL,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_ip_time (ip, created_at),
    KEY idx_user_time (username, created_at),
    KEY idx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录安全日志';

-- ── 账号登录失败计数 / 锁（按账号封禁，不封 IP）─────────────────
CREATE TABLE IF NOT EXISTS account_login_attempt (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    account_type VARCHAR(16) NOT NULL COMMENT 'agent / admin',
    account_id   BIGINT      NOT NULL,
    success      TINYINT     NOT NULL DEFAULT 0,
    created_at   DATETIME    NOT NULL,
    PRIMARY KEY (id),
    KEY idx_attempt_account (account_type, account_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录失败明细（滑动窗口统计）';

CREATE TABLE IF NOT EXISTS account_login_lock (
    account_type VARCHAR(16) NOT NULL,
    account_id   BIGINT      NOT NULL,
    locked_until DATETIME    NOT NULL,
    lock_count   INT         NOT NULL DEFAULT 1 COMMENT '24h 内触发次数，1x/6x/24x 升级',
    updated_at   DATETIME    NOT NULL,
    PRIMARY KEY (account_type, account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号登录锁定';

-- ── 账号安全配置（system_setting 种子）───────────────────────
INSERT INTO system_setting(k, v, label) VALUES
  ('security_agent_2fa_required','0','强制所有代理开启二次验证'),
  ('security_admin_2fa_required','0','强制超管开启二次验证'),
  ('security_agent_login_max_fail','5','单账号登录失败阈值（窗口内次数）'),
  ('security_agent_login_window_seconds','600','登录失败统计窗口（秒）'),
  ('security_agent_login_lock_minutes','60','达到阈值后锁定分钟数'),
  ('security_admin_login_max_fail','5','管理员登录失败阈值（窗口内次数）'),
  ('security_admin_login_window_seconds','600','管理员登录失败统计窗口（秒）'),
  ('security_admin_login_lock_minutes','30','管理员达到阈值后锁定分钟数')
ON DUPLICATE KEY UPDATE k=VALUES(k);
