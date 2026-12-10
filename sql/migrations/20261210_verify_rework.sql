-- 验证完善（批 1）：账号级有效期、超级密码、解绑配额、解绑审计、版本/公告配置
-- 幂等写法：先查 information_schema，缺列才 ALTER（MySQL 8.0 没有 ADD COLUMN IF NOT EXISTS）
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_user'
                  AND COLUMN_NAME = 'expire_time') = 0,
  'ALTER TABLE client_user ADD COLUMN expire_time datetime DEFAULT NULL COMMENT ''账号有效期（充值累加，心跳按它判定）''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_user'
                  AND COLUMN_NAME = 'super_password') = 0,
  'ALTER TABLE client_user ADD COLUMN super_password varchar(128) DEFAULT NULL COMMENT ''超级密码 BCrypt（改密用）''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_user'
                  AND COLUMN_NAME = 'unbind_count') = 0,
  'ALTER TABLE client_user ADD COLUMN unbind_count int NOT NULL DEFAULT 0 COMMENT ''已解绑次数''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_user'
                  AND COLUMN_NAME = 'last_unbind_time') = 0,
  'ALTER TABLE client_user ADD COLUMN last_unbind_time datetime DEFAULT NULL COMMENT ''最后一次解绑时间（冷却判定）''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

CREATE TABLE IF NOT EXISTS `client_unbind_log` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `user_id`     bigint NOT NULL,
  `username`    varchar(64)  DEFAULT NULL,
  `hwid`        varchar(128) DEFAULT NULL,
  `ip`          varchar(64)  DEFAULT NULL,
  `result`      varchar(16)  NOT NULL COMMENT 'ok/fail',
  `message`     varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_unbind_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端解绑审计';

INSERT INTO system_setting (`k`, `v`, `label`) VALUES
 ('client.latest_version',     '1.0.0',  '客户端最新版本'),
 ('client.force_update',       '0',      '强制更新 1/0'),
 ('client.soft_stop',          '0',      '停服开关 1/0'),
 ('client.download_url',       '',       '更新下载地址'),
 ('client.changelog',          '',       '更新说明'),
 ('client.heartbeat_interval_ms', '30000', '心跳间隔（毫秒）'),
 ('client.bulletin_title',     '',       '公告标题'),
 ('client.bulletin_content',   '',       '公告内容')
ON DUPLICATE KEY UPDATE `k` = `k`;
