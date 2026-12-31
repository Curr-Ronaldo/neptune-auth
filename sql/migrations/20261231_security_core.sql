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

-- ── IP 封禁表（初版：进程内实现，表留给多实例/重启保留）────
CREATE TABLE IF NOT EXISTS ip_block (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    ip           VARCHAR(64)  NOT NULL COMMENT 'IPv4 或 IPv6 /64 归一化键',
    reason       VARCHAR(255) NULL,
    blocked_until DATETIME    NOT NULL,
    block_count  INT          NOT NULL DEFAULT 1,
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ip (ip),
    KEY idx_until (blocked_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='IP 封禁记录';
