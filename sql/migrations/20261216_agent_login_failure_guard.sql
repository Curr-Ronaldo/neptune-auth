CREATE TABLE IF NOT EXISTS agent_login_failure_guard (
    agent_id BIGINT NOT NULL PRIMARY KEY,
    failure_1_at DATETIME(6) NULL,
    failure_2_at DATETIME(6) NULL,
    failure_3_at DATETIME(6) NULL,
    failure_4_at DATETIME(6) NULL,
    failure_5_at DATETIME(6) NULL,
    frozen_at DATETIME(6) NULL,
    updated_at DATETIME(6) NOT NULL,
    KEY idx_agent_login_guard_frozen(frozen_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
