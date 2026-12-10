-- 备份日志：记录每次数据库备份的产物与结果
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

CREATE TABLE IF NOT EXISTS `backup_log` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `file_name`   varchar(255) NOT NULL COMMENT '备份文件名',
  `file_size`   bigint NOT NULL DEFAULT 0 COMMENT '字节数',
  `db_name`     varchar(64) DEFAULT NULL,
  `mode`        varchar(16) NOT NULL DEFAULT 'manual' COMMENT 'manual / scheduled / pre-migrate',
  `result`      varchar(16) NOT NULL DEFAULT 'ok' COMMENT 'ok / fail',
  `message`     varchar(500) DEFAULT NULL,
  `operator`    varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_backup_time` (`create_time`),
  KEY `idx_backup_result` (`result`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据库备份日志';
