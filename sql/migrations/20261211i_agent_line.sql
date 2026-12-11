-- 总代理自有价格线：每个总代理可以定义自己这条线的平台基准单价与等级折扣
-- 约束：线基准价 >= 平台基准价（最多只能相等，不能更低）

CREATE TABLE IF NOT EXISTS agent_line (
  root_agent_id BIGINT NOT NULL COMMENT '总代理 id（该线的根）',
  base_unit_price DECIMAL(12,4) NOT NULL COMMENT '该线平台基准单价（每小时）',
  update_by VARCHAR(64) DEFAULT NULL,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (root_agent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='总代理价格线';

-- 等级档次按线隔离：root_agent_id = 0 表示平台默认档
ALTER TABLE agent_tier
  ADD COLUMN root_agent_id BIGINT NOT NULL DEFAULT 0 COMMENT '所属总代理线（0=平台默认）' AFTER id;

-- 原来的 level 唯一约束改成 (root_agent_id, level)
ALTER TABLE agent_tier DROP INDEX uk_level;
ALTER TABLE agent_tier ADD UNIQUE KEY uk_line_level (root_agent_id, level);