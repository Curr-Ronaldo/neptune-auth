-- 2026-12-28 环境检测白名单细化到规则粒度
--
-- 场景：只想放过某台机器上的某一条高危软件规则（比如它装了 Cheat Engine 但玩家只是拿来做别的事），
--       命中其它规则（调试器 / IDA / 脱壳链 / 内核隐藏驱动 / 自身被调试）仍然照常封号。
--
-- 语义：
--   rule_type = '' AND rule_pattern = ''  → 整机豁免（旧行为：不扫描、不封、不自删）
--   rule_type = 'exe_name' AND rule_pattern = 'cheatengine.exe' → 只豁免这一条规则
--
-- 规则改动/删除后，白名单按 rule_type + rule_pattern 快照继续生效，不会被静默失效。

ALTER TABLE client_env_whitelist
  ADD COLUMN rule_id BIGINT NULL AFTER hwid,
  ADD COLUMN rule_type VARCHAR(24) NOT NULL DEFAULT '' AFTER rule_id,
  ADD COLUMN rule_pattern VARCHAR(128) NOT NULL DEFAULT '' AFTER rule_type;

-- 每 hwid 唯一 → 每 (hwid, 规则) 唯一
ALTER TABLE client_env_whitelist DROP INDEX uk_env_whitelist_hwid;
ALTER TABLE client_env_whitelist
  ADD UNIQUE KEY uk_env_whitelist_scope (hwid, rule_type, rule_pattern);

-- 上报记录：记录被规则级白名单放过、因此没有计入封禁的命中项数量
ALTER TABLE client_env_report
  ADD COLUMN exempt_hits INT NOT NULL DEFAULT 0 AFTER hit_count;
