-- 代理权限（页面 + 操作级）
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

CREATE TABLE IF NOT EXISTS `agent_permission` (
  `id`          bigint NOT NULL AUTO_INCREMENT,
  `agent_id`    bigint NOT NULL,
  `perm_key`    varchar(64) NOT NULL COMMENT '如 cards:view / generate:create；__none__ 表示显式无权限',
  `create_by`   varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_perm` (`agent_id`,`perm_key`),
  KEY `idx_perm_agent` (`agent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='代理权限项（无行=默认全部允许）';
