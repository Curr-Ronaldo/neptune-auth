-- 2026-12-17 环境检测规则精简：只保留高危破解/作弊工具，并把备注列改为分类
-- 低风险通用工具（十六进制/PE 编辑器、Sysinternals 工具、Wireshark、DbgView）不再收录

DELETE FROM client_env_rule
WHERE (match_type='exe_name' AND pattern IN
       ('cff explorer.exe','resourcehacker.exe','hxd.exe','010editor.exe','procexp.exe','procmon.exe',
        'autorunsc.exe','autoruns.exe','tcpview.exe','wireshark.exe','dbgview.exe'))
   OR (match_type='name_keyword' AND pattern IN
       ('CFF Explorer','Resource Hacker','HxD','010 Editor','Wireshark'));

UPDATE client_env_rule SET note='内存修改器' WHERE
  (match_type='exe_name' AND pattern IN ('cheatengine-x86_64.exe','cheatengine-i386.exe','cheatengine.exe','artmoney.exe'))
  OR (match_type='name_keyword' AND pattern IN ('Cheat Engine','ArtMoney'));

UPDATE client_env_rule SET note='调试器/逆向' WHERE
  (match_type='exe_name' AND pattern IN
   ('x64dbg.exe','x32dbg.exe','x96dbg.exe','ollydbg.exe','windbg.exe','windbgx.exe',
    'ida.exe','ida64.exe','idaq.exe','idaq64.exe','idaw.exe','idaw64.exe',
    'dnspy.exe','dnspy-x86.exe','ghidrarun.exe','binaryninja.exe',
    'radare2.exe','rizin.exe','cutter.exe','hopper.exe'))
  OR (match_type='name_keyword' AND pattern IN
   ('x64dbg','IDA Pro','IDA Free','dnSpy','Ghidra','OllyDbg','WinDbg',
    'ReClass','Binary Ninja','Radare2','Rizin','Cutter','Hopper'));

UPDATE client_env_rule SET note='脱壳/修复' WHERE
  (match_type='exe_name' AND pattern IN ('scylla.exe','importrec.exe','de4dot.exe','pe-bear.exe'))
  OR (match_type='name_keyword' AND pattern IN ('Scylla','ImportREC','PE-bear'));

UPDATE client_env_rule SET note='进程隐藏/反调试' WHERE
  (match_type='exe_name' AND pattern IN ('processhacker.exe','systeminformer.exe'))
  OR (match_type='name_keyword' AND pattern IN ('Process Hacker','System Informer'))
  OR (match_type='service_name' AND pattern IN ('dbk64','KProcessHacker','TitanHide'));

UPDATE client_env_rule SET note='抓包/中间人' WHERE
  (match_type='exe_name' AND pattern IN ('fiddler.exe','reqable.exe','charles.exe','mitmproxy.exe','httpdebuggerui.exe'))
  OR (match_type='name_keyword' AND pattern IN ('Fiddler','Reqable','Charles','mitmproxy','HTTP Debugger'));

UPDATE client_env_rule SET note='调试器附加' WHERE match_type='debugger_attached' AND pattern='debugger_attached';
