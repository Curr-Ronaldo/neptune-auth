-- 版本发布日志：自动更新 / 网盘两条渠道的分发记录
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

CREATE TABLE IF NOT EXISTS `release_log` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `version`     varchar(32) NOT NULL COMMENT '版本号，如 1.4.2',
  `channel`     varchar(16) NOT NULL DEFAULT 'auto' COMMENT 'auto=自动更新 / netdisk=网盘',
  `file_name`   varchar(255) DEFAULT NULL COMMENT '安装包/更新包文件名',
  `file_url`    varchar(500) DEFAULT NULL COMMENT '下载地址（网盘链接或更新服务器 URL）',
  `file_size`   bigint NOT NULL DEFAULT 0 COMMENT '字节数',
  `result`      varchar(16) NOT NULL DEFAULT 'ok' COMMENT 'ok / fail / rollback',
  `is_current`  tinyint NOT NULL DEFAULT 0 COMMENT '是否当前线上版本',
  `note`        varchar(500) DEFAULT NULL,
  `operator`    varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_release_time` (`create_time`),
  KEY `idx_release_channel` (`channel`),
  KEY `idx_release_version` (`version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='版本发布日志（自动更新/网盘）';
