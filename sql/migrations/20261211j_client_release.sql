-- 客户端版本发布（自动更新）
CREATE TABLE IF NOT EXISTS `client_release` (
  `id`                bigint       NOT NULL AUTO_INCREMENT,
  `version`           varchar(32)  NOT NULL COMMENT '版本号 1.0.3（逐段数字比较）',
  `channel`           varchar(16)  NOT NULL DEFAULT 'stable' COMMENT 'stable/beta',
  `file_name`         varchar(128) NOT NULL COMMENT '发布包文件名',
  `file_size`         bigint       NOT NULL DEFAULT 0 COMMENT '字节数，客户端下载后校验',
  `sha256`            char(64)     NOT NULL DEFAULT '' COMMENT '小写 hex，客户端下载后校验',
  `download_url`      varchar(512) NOT NULL COMMENT 'Gitee 附件直链',
  `gitee_release_id`  bigint       DEFAULT NULL COMMENT 'Gitee release id，便于后台清理',
  `changelog`         text         COMMENT '更新说明（客户端原样显示）',
  `force_update`      tinyint      NOT NULL DEFAULT 0 COMMENT '1=强制更新',
  `min_version`       varchar(32)  DEFAULT NULL COMMENT '低于此版本必须更新',
  `status`            tinyint      NOT NULL DEFAULT 0 COMMENT '0草稿 / 1已发布 / 2已下线',
  `download_count`    bigint       NOT NULL DEFAULT 0,
  `create_by`         varchar(64)  DEFAULT NULL,
  `create_time`       datetime     DEFAULT CURRENT_TIMESTAMP,
  `update_time`       datetime     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`           tinyint      NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_version_channel` (`version`, `channel`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端版本发布';
