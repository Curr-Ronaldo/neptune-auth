-- 2026-12-17 环境检测上报去重：登录上报与心跳首轮上报并发到达时会各插一条
-- 服务端已改为锁内“查重 + 独立事务插入”（ClientEnvGuardService.insertDedupedReport）；
-- 本脚本清理历史重复行：同一 user_id + hwid + items_sha（或 delete_receipt）10 分钟内只保留最早一条。

DELETE r1 FROM client_env_report r1
JOIN client_env_report r2
  ON r1.user_id = r2.user_id
 AND r1.hwid = r2.hwid
 AND r1.items_sha = r2.items_sha
 AND r1.id > r2.id
 AND r1.created_at <= DATE_ADD(r2.created_at, INTERVAL 10 MINUTE)
WHERE r1.items_sha IS NOT NULL;

DELETE r1 FROM client_env_report r1
JOIN client_env_report r2
  ON r1.user_id = r2.user_id
 AND r1.hwid = r2.hwid
 AND r1.delete_receipt = r2.delete_receipt
 AND r1.id > r2.id
 AND r1.created_at <= DATE_ADD(r2.created_at, INTERVAL 10 MINUTE)
WHERE r1.delete_receipt IS NOT NULL;
