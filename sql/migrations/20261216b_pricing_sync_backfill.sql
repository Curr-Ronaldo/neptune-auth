-- 一次性补齐 2026-12-16 平台基准价 0.08 -> 0.07 调整后仍停留在旧值的代理、价格线和卡型报价。
-- 以最近一条平台调价记录的比例为基准，并用 system_setting 标记保证重复执行不会二次缩放。

SET @last_id := (SELECT id FROM platform_pricing_log ORDER BY id DESC LIMIT 1);
SET @old_price := (SELECT old_price FROM platform_pricing_log WHERE id = @last_id);
SET @new_price := (SELECT new_price FROM platform_pricing_log WHERE id = @last_id);
SET @ratio := IF(@old_price > 0 AND @new_price > 0, @new_price / @old_price, NULL);
SET @marker := CONCAT('pricing_sync_backfill_', COALESCE(@last_id, 0));
SET @already := (SELECT COUNT(*) FROM system_setting WHERE k = @marker);
SET @admin_agent_id := (SELECT id FROM agent WHERE username = 'admin' AND deleted = 0 LIMIT 1);

START TRANSACTION;

-- 价格线：已等于新基准价的保持不动，等于旧基准价的切到新价，其余按比例保留线溢价。
UPDATE agent_line
SET base_unit_price = CASE
        WHEN base_unit_price = @new_price THEN @new_price
        WHEN base_unit_price = @old_price THEN @new_price
        ELSE ROUND(base_unit_price * @ratio, 4)
    END,
    update_by = 'pricing-backfill'
WHERE @already = 0
  AND @ratio IS NOT NULL;

-- 总代理：平台基准价或所属价格线价。
UPDATE agent a
LEFT JOIN agent_line l ON l.root_agent_id = a.id
SET a.unit_price = COALESCE(l.base_unit_price, @new_price),
    a.update_by = 'pricing-backfill'
WHERE @already = 0
  AND @ratio IS NOT NULL
  AND a.deleted = 0
  AND (a.parent_id IS NULL OR a.parent_id = @admin_agent_id);

-- 下级代理：按最近一次平台调价比例同步，保留上下级价差。
UPDATE agent a
SET a.unit_price = ROUND(a.unit_price * @ratio, 4),
    a.update_by = 'pricing-backfill'
WHERE @already = 0
  AND @ratio IS NOT NULL
  AND a.deleted = 0
  AND a.parent_id IS NOT NULL
  AND a.parent_id <> @admin_agent_id;

-- 卡型当前报价与划线价按同一比例同步；已生成卡密、批次和流水快照不改。
UPDATE agent_card_type
SET unit_price = ROUND(unit_price * @ratio, 4),
    original_price = ROUND(original_price * @ratio, 4),
    update_by = 'pricing-backfill'
WHERE @already = 0
  AND @ratio IS NOT NULL
  AND deleted = 0;

INSERT IGNORE INTO system_setting (k, v, label)
SELECT @marker, '1', '价格同步一次性补齐'
FROM DUAL
WHERE @already = 0
  AND @ratio IS NOT NULL;

COMMIT;
