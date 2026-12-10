-- P0-1：设备指纹表 + 证书 pin 上报表
-- 幂等：与 20261210_verify_rework.sql 同一套 information_schema 守卫写法
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

CREATE TABLE IF NOT EXISTS `client_device` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `user_id`     bigint NOT NULL,
  `fingerprint` char(64) NOT NULL COMMENT 'SHA-256 十六进制大写',
  `components`  json DEFAULT NULL COMMENT '5 项采集值，模糊匹配用',
  `first_seen`  datetime DEFAULT CURRENT_TIMESTAMP,
  `last_seen`   datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `ip`          varchar(64) DEFAULT NULL,
  `status`      varchar(16) NOT NULL DEFAULT 'active' COMMENT 'active/revoked',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_fp` (`user_id`,`fingerprint`),
  KEY `idx_fp` (`fingerprint`),
  KEY `idx_device_user` (`user_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端设备指纹';

CREATE TABLE IF NOT EXISTS `client_pin_report` (
  `id`           bigint NOT NULL AUTO_INCREMENT,
  `user_id`      bigint DEFAULT NULL,
  `pin_set_hash` char(16) NOT NULL COMMENT '客户端上报的 pin 集合摘要（轮换灰度依据）',
  `cert_spki`    varchar(64) DEFAULT NULL COMMENT '本次握手实际看到的 SPKI base64 摘要',
  `result`       varchar(16) NOT NULL COMMENT 'ok/unpinned/chain_fail',
  `ip`           varchar(64) DEFAULT NULL,
  `create_time`  datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pin_hash` (`pin_set_hash`),
  KEY `idx_pin_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='证书 pin 上报';
