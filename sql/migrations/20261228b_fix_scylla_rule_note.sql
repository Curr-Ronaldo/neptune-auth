-- 2026-12-28 修复 scylla.exe 规则备注乱码
--
-- 2026-12-20 手工加的 exe_name|scylla.exe 这条规则，note 写成了 "??/??"
-- （写入时字符集不是 UTF-8，中文被替换成了问号），页面备注列显示成 ??/??。
-- 这里统一改回「脱壳/修复」，与同组的 importrec.exe / de4dot.exe / pe-bear.exe 保持一致。

UPDATE client_env_rule
SET note = '脱壳/修复', updated_at = NOW(6)
WHERE match_type = 'exe_name'
  AND pattern = 'scylla.exe'
  AND (note IS NULL OR note = '??/??' OR note = '');
