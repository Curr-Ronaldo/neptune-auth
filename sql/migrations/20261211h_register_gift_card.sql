-- 注册赠送：用「卡密类型」代替原来的「试用期小时数」
-- 0 = 关闭；>0 = card_type.id，注册后自动发一张该类型的卡并直接激活
INSERT INTO system_setting (k, v, label)
SELECT 'auth_register_gift_card_type', '0', '注册赠送卡密类型'
WHERE NOT EXISTS (SELECT 1 FROM system_setting WHERE k = 'auth_register_gift_card_type');