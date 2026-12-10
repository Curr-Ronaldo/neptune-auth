-- 解绑规则升级：记录解绑方式与扣除时长
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_unbind_log'
                  AND COLUMN_NAME = 'mode') = 0,
  'ALTER TABLE client_unbind_log ADD COLUMN mode varchar(16) DEFAULT NULL COMMENT ''self=自助扣时长 / agent=代理免费 / admin''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_unbind_log'
                  AND COLUMN_NAME = 'deduct_hours') = 0,
  'ALTER TABLE client_unbind_log ADD COLUMN deduct_hours int NOT NULL DEFAULT 0 COMMENT ''本次解绑扣除的授权小时数''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
