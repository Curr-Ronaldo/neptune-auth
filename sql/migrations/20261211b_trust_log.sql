-- P0-1 第二批：信任分上报表
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

CREATE TABLE IF NOT EXISTS `client_trust_log` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `user_id`     bigint DEFAULT NULL,
  `session_id`  varchar(48) DEFAULT NULL,
  `score`       int NOT NULL DEFAULT 0 COMMENT '0~100 信任分',
  `missing`     varchar(255) DEFAULT NULL COMMENT '缺失校验项 JSON',
  `items`       varchar(512) DEFAULT NULL COMMENT '各项明细 JSON',
  `ip`          varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_trust_user` (`user_id`),
  KEY `idx_trust_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端信任分上报';
