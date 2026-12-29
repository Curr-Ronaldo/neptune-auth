-- 2026-12-17 全站 IP 只保留 IPv4：历史日志里的 IPv6 一律清空，IPv4-mapped IPv6 还原为 IPv4。
-- 执行一次即可；之后新写入的 IP 由 ClientIpUtils 保证只有 IPv4（没有 IPv4 时为空）。

-- 1) IPv4-mapped IPv6（::ffff:a.b.c.d）还原成 IPv4
UPDATE admin SET last_login_ip = SUBSTRING(last_login_ip, 8)
 WHERE LOWER(last_login_ip) LIKE '::ffff:%' AND SUBSTRING(last_login_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE admin_audit_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent SET last_login_ip = SUBSTRING(last_login_ip, 8)
 WHERE LOWER(last_login_ip) LIKE '::ffff:%' AND SUBSTRING(last_login_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent_log SET source_ip = SUBSTRING(source_ip, 8)
 WHERE LOWER(source_ip) LIKE '::ffff:%' AND SUBSTRING(source_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent_redeem_order SET client_ip = SUBSTRING(client_ip, 8)
 WHERE LOWER(client_ip) LIKE '::ffff:%' AND SUBSTRING(client_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_card_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_device SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_env_report SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_integrity_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_login_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_pin_report SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_session SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_trust_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_unbind_log SET ip = SUBSTRING(ip, 8)
 WHERE LOWER(ip) LIKE '::ffff:%' AND SUBSTRING(ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET last_heartbeat_ip = SUBSTRING(last_heartbeat_ip, 8)
 WHERE LOWER(last_heartbeat_ip) LIKE '::ffff:%' AND SUBSTRING(last_heartbeat_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET last_login_ip = SUBSTRING(last_login_ip, 8)
 WHERE LOWER(last_login_ip) LIKE '::ffff:%' AND SUBSTRING(last_login_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET register_ip = SUBSTRING(register_ip, 8)
 WHERE LOWER(register_ip) LIKE '::ffff:%' AND SUBSTRING(register_ip, 8) REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';

-- 2) 其余非 IPv4 一律置空（IPv6、空串、非法值）；用空串兼容 NOT NULL 的列
UPDATE admin SET last_login_ip = '' WHERE last_login_ip IS NOT NULL AND last_login_ip <> '' AND last_login_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE admin_audit_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent SET last_login_ip = '' WHERE last_login_ip IS NOT NULL AND last_login_ip <> '' AND last_login_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent_log SET source_ip = '' WHERE source_ip IS NOT NULL AND source_ip <> '' AND source_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE agent_redeem_order SET client_ip = '' WHERE client_ip IS NOT NULL AND client_ip <> '' AND client_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_card_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_device SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_env_report SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_integrity_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_login_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_pin_report SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_session SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_trust_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_unbind_log SET ip = '' WHERE ip IS NOT NULL AND ip <> '' AND ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET last_heartbeat_ip = '' WHERE last_heartbeat_ip IS NOT NULL AND last_heartbeat_ip <> '' AND last_heartbeat_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET last_login_ip = '' WHERE last_login_ip IS NOT NULL AND last_login_ip <> '' AND last_login_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
UPDATE client_user SET register_ip = '' WHERE register_ip IS NOT NULL AND register_ip <> '' AND register_ip NOT REGEXP '^[0-9]{1,3}([.][0-9]{1,3}){3}$';
