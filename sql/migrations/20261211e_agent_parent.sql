-- 代理层级：上级代理（NULL = 根代理）
-- 执行：cmd /c "mysql -h127.0.0.1 -uroot -proot --default-character-set=utf8mb4 neptune_auth < 本文件"

SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'agent'
                  AND COLUMN_NAME = 'parent_id') = 0,
  'ALTER TABLE agent ADD COLUMN parent_id bigint DEFAULT NULL COMMENT ''上级代理 ID，NULL=根代理''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @sql := IF((SELECT COUNT(*) FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'agent'
                  AND INDEX_NAME = 'idx_agent_parent') = 0,
  'ALTER TABLE agent ADD INDEX idx_agent_parent (parent_id)',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
