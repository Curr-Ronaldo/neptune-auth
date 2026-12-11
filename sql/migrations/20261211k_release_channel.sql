-- 发布渠道（Gitee / 自建 / 国内 CDN …）
-- 目的：Gitee 挂了或限速时，后台把它的渠道停用、启用备用渠道，
--       客户端仍然只请求 /client/version，无感切换。
CREATE TABLE IF NOT EXISTS `release_channel` (
  `id`            bigint      NOT NULL AUTO_INCREMENT,
  `code`          varchar(32) NOT NULL COMMENT '渠道标识：gitee / self / cdn',
  `name`          varchar(64) NOT NULL COMMENT '显示名，如 Gitee Releases',
  `priority`      int         NOT NULL DEFAULT 100 COMMENT '数字越小优先级越高',
  `enabled`       tinyint     NOT NULL DEFAULT 1 COMMENT '1 启用 / 0 停用',
  `remark`        varchar(255) DEFAULT NULL,
  `create_time`   datetime    DEFAULT CURRENT_TIMESTAMP,
  `update_time`   datetime    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted`       tinyint     NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`code`),
  KEY `idx_enabled_priority` (`enabled`, `priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端发布渠道';

INSERT INTO `release_channel` (`code`, `name`, `priority`, `enabled`, `remark`)
VALUES ('gitee', 'Gitee Releases', 10, 1, '默认渠道，附件直链')
ON DUPLICATE KEY UPDATE `name` = VALUES(`name`);
