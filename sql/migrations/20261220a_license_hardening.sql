-- 许可校验加固：缩短心跳间隔与会话 TTL（面板「安全配置」同名键，60 秒缓存后生效）。
-- 心跳 60 秒，会话 TTL 3 分钟（服务端要求 >= 2 * 心跳 + 30 秒 = 150 秒）。
INSERT INTO system_setting(k,v,label) VALUES('auth_heartbeat_interval','60','心跳间隔（秒）')
ON DUPLICATE KEY UPDATE v=VALUES(v);
INSERT INTO system_setting(k,v,label) VALUES('auth_session_ttl','3','会话有效期（分钟）')
ON DUPLICATE KEY UPDATE v=VALUES(v);
