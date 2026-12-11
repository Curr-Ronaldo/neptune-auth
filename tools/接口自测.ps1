# 验证后端自测脚本（批 1：账号有效期 / 充值 / 解绑 / 心跳续期 / 限流 / 版本公告）
#
# 用法（后端必须在跑）：
#   powershell -File tools\auth_smoke.ps1
#   powershell -File tools\auth_smoke.ps1 -BaseUrl http://127.0.0.1:8081
#
# 注意：
# 1. 限流计数在服务端内存里，连跑两次可能撞上 429 —— 跑之前重启后端最稳。
# 2. 会往库里写：smoke<时间> 测试账号（A/B/C 三个）、SMOKE-*-A/B 测试卡、兑换/解绑记录。
# 3. 本文件必须带 UTF-8 BOM，否则 Windows PowerShell 5.1 按 GBK 读会把中文注释解析崩掉。

param(
    [string]$BaseUrl = 'http://127.0.0.1:8081',
    [string]$MysqlExe = 'F:\EServer-data\childApp\server\mysql-8.0\bin\mysql.exe',
    [string]$Db = 'neptune_auth'
)

$ErrorActionPreference = 'Stop'
$script:pass = 0
$script:fail = 0
$tag = Get-Date -Format 'HHmmss'

# ── HTTP ──────────────────────────────────────────────────────
function Api {
    param([string]$Method, [string]$Path, [hashtable]$Body, [string]$Token)
    $url = "$BaseUrl$Path"
    try {
        $req = [System.Net.HttpWebRequest]::Create($url)
        $req.Method = $Method
        $req.Timeout = 20000
        $req.ReadWriteTimeout = 20000
        $req.ContentType = 'application/json; charset=utf-8'
        if ($Token) { $req.Headers.Add('Authorization', "Bearer $Token") }
        if ($Method -ne 'GET') {
            $json = if ($Body) { $Body | ConvertTo-Json -Compress } else { '{}' }
            $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
            $req.ContentLength = $bytes.Length
            $stream = $req.GetRequestStream()
            $stream.Write($bytes, 0, $bytes.Length)
            $stream.Close()
        }
        $resp = $null
        try {
            $resp = $req.GetResponse()
        } catch [System.Net.WebException] {
            $resp = $_.Exception.Response
        }
        if (-not $resp) { return @{ Status = 0; Body = @{ error = 'no response' } } }
        $status = [int]$resp.StatusCode
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream(), [System.Text.Encoding]::UTF8)
        $text = $sr.ReadToEnd()
        $sr.Close()
        $resp.Close()
        $parsed = $null
        try { $parsed = $text | ConvertFrom-Json } catch { $parsed = New-Object psobject -Property @{ raw = $text } }
        return @{ Status = $status; Body = $parsed }
    } catch {
        return @{ Status = 0; Body = New-Object psobject -Property @{ error = $_.Exception.Message } }
    }
}

# ── MySQL ─────────────────────────────────────────────────────
function Mysql {
    param([string]$Query)
    # mysql 会把 "Using a password on the command line" 写到 stderr，
    # 在 $ErrorActionPreference='Stop' 下会被当成终止错误，这里局部放开并过滤掉。
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & $MysqlExe -h 127.0.0.1 -u root -proot --default-character-set=utf8mb4 -N -e "USE $Db; $Query" 2>&1
        return @($out | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] })
    } finally {
        $ErrorActionPreference = $old
    }
}

function Sql { param([string]$Query) Mysql $Query | Out-Null }
function SqlScalar { param([string]$Query)
    $rows = @(Mysql $Query)
    if ($rows.Count -gt 0) { return ([string]$rows[0]).Trim() }
    return ''
}

# ── 断言 ──────────────────────────────────────────────────────
function Check {
    param([string]$Name, [bool]$Ok, [string]$Detail = '')
    if ($Ok) {
        $script:pass++
        Write-Host ("  [PASS] {0}" -f $Name) -ForegroundColor Green
    } else {
        $script:fail++
        Write-Host ("  [FAIL] {0}  {1}" -f $Name, $Detail) -ForegroundColor Red
    }
}

function Section { param([string]$T) Write-Host "`n== $T" -ForegroundColor Cyan }

function Brief { param($Body) return ($Body | ConvertTo-Json -Compress -Depth 4) }

# ══ 准备测试数据 ══════════════════════════════════════════════
$typeId = (Mysql "SELECT id FROM agent_card_type ORDER BY id LIMIT 1;" | Select-Object -First 1)
if (-not $typeId) { throw '库里没有 agent_card_type，先建一个卡密类型' }
$typeId = "$typeId".Trim()

$cardA = "SMOKE-$tag-A"
$cardB = "SMOKE-$tag-B"
Sql "DELETE FROM agent_card WHERE code LIKE 'SMOKE-$tag-%';"
Sql "INSERT INTO agent_card (card_type_id, agent_id, code, status, batch_id, duration_days, unit_price, points_cost, machine_code, redeemed_count, create_by) VALUES ($typeId, 1, '$cardA', 'unused', 'smoke', 30, 2.0, 30, '', 0, 'smoke'), ($typeId, 1, '$cardB', 'unused', 'smoke', 7, 2.0, 7, '', 0, 'smoke');"

# 找一张"已激活但没充过账号"的老卡，用来验证"设备激活过的卡不能充账号"
$oldCard = (Mysql "SELECT code FROM agent_card WHERE status = 'activated' AND (user_id IS NULL OR user_id = 0) AND code NOT LIKE 'SMOKE-%' ORDER BY id LIMIT 1;" | Select-Object -First 1)
if ($oldCard) { $oldCard = "$oldCard".Trim() }

$userA = "smoke${tag}a"
$userB = "smoke${tag}b"
$userC = "smoke${tag}c"
$pwd = 'smoke123456'
$hwidA = "SMOKE-HWID-$tag"

Write-Host "账号 A=$userA B=$userB C=$userC / 机器码 $hwidA"
Write-Host "卡 A=$cardA (30天) B=$cardB (7天) 老卡=$oldCard"

# ══ 1 元信息 ═════════════════════════════════════════════════
Section '1 元信息'
$v = Api GET '/api/v1/client/version?soft=Neptune&v=1.0.0'
Check 'GET /client/version 返回最新版本' ($v.Status -eq 200 -and $v.Body.latest) (Brief $v.Body)
Check '心跳间隔已下发' ($v.Body.heartbeat_interval_ms -ge 1000) $v.Body.heartbeat_interval_ms
$b = Api GET '/api/v1/client/bulletin'
Check 'GET /client/bulletin' ($b.Status -eq 200 -and $b.Body.ok) (Brief $b.Body)

# ══ 2 注册（带卡 = 注册即充值）═══════════════════════════════
Section '2 注册'
$r1 = Api POST '/api/v1/client/register' @{ username = $userA; password = $pwd; hwid = $hwidA; card = $cardA }
Check 'register 带卡成功' ($r1.Body.ok -eq $true) (Brief $r1.Body)
Check 'register 已把卡充进账号（expire_at 非空）' ($null -ne $r1.Body.expire_at) (Brief $r1.Body)
$userIdA = $r1.Body.user_id
Check 'repeat register 同名被拒' ((Api POST '/api/v1/client/register' @{ username = $userA; password = $pwd; hwid = $hwidA }).Status -ne 200)

# ══ 3 登录 ═══════════════════════════════════════════════════
Section '3 登录'
$l1 = Api POST '/api/v1/client/login' @{ username = $userA; password = $pwd; hwid = $hwidA }
Check 'login 成功' ($l1.Body.ok -eq $true) (Brief $l1.Body)
Check 'login 返回账号有效期（remain_seconds > 0）' ($l1.Body.account.remain_seconds -gt 0) (Brief $l1.Body.account)
Check 'login 返回 ttl_seconds（会话 TTL 可配）' ($l1.Body.ttl_seconds -gt 0) $l1.Body.ttl_seconds
$sidA = $l1.Body.session_id

# ══ 4 卡密充值 ═══════════════════════════════════════════════
Section '4 卡密充值'
$r2 = Api POST '/api/v1/client/recharge' @{ session_id = $sidA; code = $cardA; machine_code = $hwidA }
Check '同一张卡重复充值被拒' ($r2.Status -ne 200) (Brief $r2.Body)

$r3 = Api POST '/api/v1/client/recharge' @{ session_id = $sidA; code = $cardB; machine_code = $hwidA }
Check '第二张卡充值成功' ($r3.Body.ok -eq $true) (Brief $r3.Body)
Check '天数 = 卡面 7 天' ([int]$r3.Body.add_days -eq 7) $r3.Body.add_days
if ($r3.Body.account_expire_before -and $r3.Body.account_expire_after) {
    $delta = ([datetime]$r3.Body.account_expire_after - [datetime]$r3.Body.account_expire_before).TotalDays
    Check '充值前后差值 = 7 天（天数叠加，不是覆盖）' ([math]::Abs($delta - 7) -lt 0.01) "delta=$delta"
}

if ($oldCard) {
    $r4 = Api POST '/api/v1/client/recharge' @{ session_id = $sidA; code = $oldCard; machine_code = $hwidA }
    Check '已用于设备激活的老卡不能充账号' ($r4.Status -ne 200) (Brief $r4.Body)
} else {
    Write-Host '  [SKIP] 库里没有"已激活未充账号"的老卡' -ForegroundColor Yellow
}

$r5 = Api POST '/api/v1/client/recharge' @{ username = $userA; password = 'wrong-password'; code = $cardB; machine_code = $hwidA }
Check '错误密码不能充值（401）' ($r5.Status -eq 401) (Brief $r5.Body)

# ══ 5 心跳续期 ═══════════════════════════════════════════════
Section '5 心跳续期'
$e1 = $null
$monotonic = $true
for ($i = 1; $i -le 3; $i++) {
    Start-Sleep -Milliseconds 1100
    $h = Api POST '/api/v1/client/heartbeat' @{ session_id = $sidA; hwid = $hwidA }
    if ($h.Status -ne 200) { $monotonic = $false; Check "心跳第 $i 次失败" $false (Brief $h.Body); break }
    $cur = [datetime]$h.Body.session_expire_at
    if ($e1 -and $cur -le $e1) { $monotonic = $false }
    $e1 = $cur
}
Check '心跳连续 3 次且 session_expire_at 单调递增（会话不再 30 分钟硬死）' $monotonic

$h2 = Api POST '/api/v1/client/heartbeat' @{ session_id = $sidA; hwid = 'OTHER-MACHINE' }
Check '心跳带错误机器码被拒（403）' ($h2.Status -eq 403) (Brief $h2.Body)

# ══ 6 到期强制退出 ═══════════════════════════════════════════
Section '6 到期语义'
Sql "UPDATE client_user SET expire_time = DATE_SUB(NOW(), INTERVAL 1 DAY) WHERE id = $userIdA;"
Sql "UPDATE agent_card SET expire_time = DATE_SUB(NOW(), INTERVAL 1 DAY) WHERE user_id = $userIdA;"
$h3 = Api POST '/api/v1/client/heartbeat' @{ session_id = $sidA; hwid = $hwidA }
Check '账号到期 → 401 + force_exit=true + reason=expired' ($h3.Status -eq 401 -and $h3.Body.force_exit -eq $true -and $h3.Body.reason -eq 'expired') (Brief $h3.Body)
Sql "UPDATE client_user SET expire_time = DATE_ADD(NOW(), INTERVAL 30 DAY) WHERE id = $userIdA;"
Sql "UPDATE agent_card SET expire_time = DATE_ADD(NOW(), INTERVAL 30 DAY) WHERE user_id = $userIdA;"

# ══ 7 解绑 ═══════════════════════════════════════════════════
Section '7 解绑'
$l2 = Api POST '/api/v1/client/login' @{ username = $userA; password = $pwd; hwid = $hwidA }
$sid2 = $l2.Body.session_id
Check '到期恢复后能重新登录' ($l2.Body.ok -eq $true) (Brief $l2.Body)

$u1 = Api POST '/api/v1/client/unbind' @{ username = $userA; password = $pwd }
Check '在线时解绑 → 409 拒绝' ($u1.Status -eq 409) (Brief $u1.Body)

Api POST '/api/v1/client/logout' @{ session_id = $sid2; reason = 'smoke' } | Out-Null
$u2 = Api POST '/api/v1/client/unbind' @{ username = $userA; password = $pwd }
Check '离线后解绑成功' ($u2.Body.ok -eq $true) (Brief $u2.Body)
Check '解绑不限次数（unbind_left = -1）' ([int]$u2.Body.unbind_left -eq -1) $u2.Body.unbind_left
Check '解绑释放了卡上的机器码' ([int]$u2.Body.released_cards -ge 1) $u2.Body.released_cards

$newHwid = "SMOKE-NEW-HWID-$tag"
$l3 = Api POST '/api/v1/client/login' @{ username = $userA; password = $pwd; hwid = $newHwid }
Check '解绑后新机器可登录' ($l3.Body.ok -eq $true) (Brief $l3.Body)
if ($l3.Body.session_id) { Api POST '/api/v1/client/logout' @{ session_id = $l3.Body.session_id; reason = 'smoke' } | Out-Null }

$u3 = Api POST '/api/v1/client/unbind' @{ username = $userA; password = $pwd }
Check '可重复解绑（每次扣 72 小时）' ($u3.Body.ok -eq $true -and [int]$u3.Body.deduct_hours -eq 72) (Brief $u3.Body)

# ══ 8 改密（超级密码，用独立账号 B，避免撞上 A 的限流计数）═══
Section '8 改密'
$regB = Api POST '/api/v1/client/register' @{ username = $userB; password = $pwd; hwid = "SMOKE-HWID-B-$tag" }
Check '账号 B 注册成功' ($regB.Body.ok -eq $true) (Brief $regB.Body)

$p1 = Api POST '/api/v1/client/password' @{ username = $userB; super_password = $pwd; new_password = 'smoke654321' }
Check '用超级密码改密成功' ($p1.Body.ok -eq $true) (Brief $p1.Body)

$lb1 = Api POST '/api/v1/client/login' @{ username = $userB; password = 'smoke654321'; hwid = "SMOKE-HWID-B-$tag" }
Check '新登录密码可用' ($lb1.Body.ok -eq $true) (Brief $lb1.Body)
if ($lb1.Body.session_id) { Api POST '/api/v1/client/logout' @{ session_id = $lb1.Body.session_id; reason = 'smoke' } | Out-Null }

$lb2 = Api POST '/api/v1/client/login' @{ username = $userB; password = $pwd; hwid = "SMOKE-HWID-B-$tag" }
Check '旧登录密码失效（401）' ($lb2.Status -eq 401) (Brief $lb2.Body)

$p2 = Api POST '/api/v1/client/password' @{ username = $userB; super_password = 'wrong-super'; new_password = 'smoke111222' }
Check '错误超级密码被拒（401）' ($p2.Status -eq 401) (Brief $p2.Body)

$p3 = Api POST '/api/v1/client/password' @{ username = $userB; super_password = $pwd; new_password = $pwd }
Check '超级密码本身不变（改密不影响 super_password）' ($p3.Body.ok -eq $true) (Brief $p3.Body)

# ══ 9 限流（独立账号 C）══════════════════════════════════════
Section '9 限流'
$regC = Api POST '/api/v1/client/register' @{ username = $userC; password = $pwd; hwid = "SMOKE-HWID-C-$tag" }
Check '账号 C 注册成功' ($regC.Body.ok -eq $true) (Brief $regC.Body)

$blocked = $false
$codes = @()
for ($i = 1; $i -le 10; $i++) {
    $x = Api POST '/api/v1/client/login' @{ username = $userC; password = 'definitely-wrong'; hwid = "SMOKE-HWID-C-$tag" }
    $codes += $x.Status
    if ($x.Status -eq 429) { $blocked = $true; break }
}
Check '同账号连续错密码会触发 429' $blocked ($codes -join ',')

# ══ 10 老接口回归 ════════════════════════════════════════════
Section '10 老接口回归'
$ag = Api POST '/api/v1/agent/login' @{ username = 'admin'; password = 'admin123' }
Check '代理登录未受影响' ($ag.Body.ok -eq $true) (Brief $ag.Body)
$ad = Api POST '/api/v1/admin/auth/login' @{ username = 'admin'; password = 'admin123' }
Check '管理员登录未受影响' ($ad.Body.ok -eq $true) (Brief $ad.Body)
$st = Api GET '/api/v1/client/status?code=NOPE'
Check '卡密查询未受影响（不存在 → 404）' ($st.Status -eq 404) (Brief $st.Body)
$hb = Api POST '/api/v1/client/heartbeat' @{ session_id = 'not-exist'; hwid = 'x' }
Check '无效会话心跳 → 401' ($hb.Status -eq 401) (Brief $hb.Body)

Section '11 设备指纹与证书 pin（P0-1）'
$adv = Api POST '/api/v1/admin/auth/login' @{ username = 'admin'; password = 'admin123' }
$atok = $adv.Body.token
$devRes = Api GET '/api/v1/admin/client-devices?page=1&page_size=5' -Token $atok
Check 'admin/client-devices 可访问' ($devRes.Status -eq 200 -and $devRes.Body.items -ne $null) ($devRes.Body.error)
$pinRes = Api GET '/api/v1/admin/pin-reports?page=1&page_size=5' -Token $atok
Check 'admin/pin-reports 可访问' ($pinRes.Status -eq 200) ($pinRes.Body.error)
$sumRes = Api GET '/api/v1/admin/pin-summary?days=7' -Token $atok
Check 'admin/pin-summary 返回分布' ($sumRes.Status -eq 200 -and $null -ne $sumRes.Body.by_pin_set) ($sumRes.Body.error)
$pr = Api POST '/api/v1/client/pin-report' @{ pin_set_hash = 'smokepinset0001'; cert_spki = 'sha256/SMOKE='; result = 'ok' }
Check 'POST /client/pin-report' ($pr.Body.ok -eq $true) ($pr.Body.error)
Section '12 解绑三规则（同网络重绑 / 异网络拦截 / 自助扣时长）'
$dUser = "dev$tag"
$dHw1 = ('A' * 32) + $tag + ('B' * 24)
$dHw2 = ('C' * 32) + $tag + ('D' * 24)
$dHw3 = ('E' * 32) + $tag + ('F' * 24)
$dCard = "DEV-$tag"
Sql "INSERT INTO agent_card (card_type_id, agent_id, code, status, batch_id, duration_days, unit_price, points_cost, machine_code, redeemed_count, create_by) VALUES ($typeId, 1, '$dCard', 'unused', 'dev', 30, 2.0, 30, '', 0, 'smoke');"

$dr = Api POST '/api/v1/client/register' @{ username = $dUser; password = 'dev123456'; hwid = $dHw1; card = $dCard; client_ip = '10.1.1.1' }
Check '设备规则账号注册+充值' ($dr.Body.ok -eq $true) ($dr.Body.error)

$dl1 = Api POST '/api/v1/client/login' @{ username = $dUser; password = 'dev123456'; hwid = $dHw1; client_ip = '10.1.1.1' }
Check '同 IP 正常登录' ($dl1.Body.ok -eq $true) ($dl1.Body.error)
$expireBefore = $dl1.Body.account.expire_at
if ($dl1.Body.session_id) { Api POST '/api/v1/client/logout' @{ session_id = $dl1.Body.session_id; reason = 'probe' } | Out-Null }

$dl2 = Api POST '/api/v1/client/login' @{ username = $dUser; password = 'dev123456'; hwid = $dHw2; client_ip = '10.1.1.1' }
Check '同网络换机 → 自动免费重绑' ($dl2.Body.ok -eq $true -and $dl2.Body.rebind -eq 'auto_same_ip') ($dl2.Body | ConvertTo-Json -Compress)
if ($dl2.Body.session_id) { Api POST '/api/v1/client/logout' @{ session_id = $dl2.Body.session_id; reason = 'probe' } | Out-Null }

$dl3 = Api POST '/api/v1/client/login' @{ username = $dUser; password = 'dev123456'; hwid = $dHw3; client_ip = '10.9.9.9' }
Check '网络也变了 → 403 + unbind_required' ($dl3.Status -eq 403 -and $dl3.Body.code -eq 'unbind_required') ($dl3.Body | ConvertTo-Json -Compress)

$dub = Api POST '/api/v1/client/unbind' @{ username = $dUser; password = 'dev123456'; client_ip = '10.9.9.9' }
Check '自助解绑成功' ($dub.Body.ok -eq $true) ($dub.Body.error)
Check '自助解绑扣除 72 小时' ([int]$dub.Body.deduct_hours -eq 72) ($dub.Body.deduct_hours)
if ($expireBefore -and $dub.Body.account_expire_at) {
    $dropHours = ([datetime]$expireBefore - [datetime]$dub.Body.account_expire_at).TotalHours
    Check '到期时间实际回退 72 小时' ([math]::Abs($dropHours - 72) -lt 0.1) "drop=$dropHours"
}

$dub2 = Api POST '/api/v1/client/unbind' @{ username = $dUser; password = 'dev123456'; client_ip = '10.9.9.9' }
Check '自助解绑不限次数（可重复）' ($dub2.Body.ok -eq $true) ($dub2.Body.error)

Section '13 代理权限（页面+操作级）'
$adm2 = Api POST '/api/v1/admin/auth/login' @{ username = 'admin'; password = 'admin123' }
$atok2 = $adm2.Body.token
Api POST '/api/v1/admin/agents/1/permissions/reset' -Token $atok2 @{} | Out-Null
$cat = Api GET '/api/v1/admin/permissions/catalog' -Token $atok2
Check '权限目录可读' ($cat.Status -eq 200 -and $cat.Body.all_keys.Count -gt 10) ($cat.Body.error)

$g0 = Api GET '/api/v1/admin/agents/1/permissions' -Token $atok2
Check '未配置时代理权限=默认全部' ($g0.Body.is_default -eq $true) ($g0.Body | ConvertTo-Json -Compress)

$sv = Api POST '/api/v1/admin/agents/1/permissions' -Token $atok2 @{ perms = @('cards:view') }
Check '保存最小权限集' ($sv.Body.ok -eq $true -and [int]$sv.Body.saved -eq 1) ($sv.Body | ConvertTo-Json -Compress)

$agTok = (Api POST '/api/v1/agent/login' @{ username = 'admin'; password = 'admin123' }).Body.token
$allow = Api GET '/api/v1/agent/cards?page=1&page_size=3' -Token $agTok
Check '已授权接口仍可访问（cards:view）' ($allow.Status -eq 200) ($allow.Body.error)
$deny = Api GET '/api/v1/agent/logs?page=1&page_size=3' -Token $agTok
Check '未授权接口被拒（logs:view）' ($deny.Status -eq 403) ($deny.Body | ConvertTo-Json -Compress)

Api POST '/api/v1/admin/agents/1/permissions/reset' -Token $atok2 @{} | Out-Null
$agTok2 = (Api POST '/api/v1/agent/login' @{ username = 'admin'; password = 'admin123' }).Body.token
$back = Api GET '/api/v1/agent/logs?page=1&page_size=3' -Token $agTok2
Check '恢复默认后重新可访问' ($back.Status -eq 200) ($back.Body.error)

Section '14 作废退款 / 恢复按当前价扣费'
$priceBefore = SqlScalar "SELECT new_price FROM platform_pricing_log ORDER BY id DESC LIMIT 1;"
$balBefore = SqlScalar "SELECT balance FROM agent WHERE id = 1;"
Sql "UPDATE agent_card_type SET enabled = 1 WHERE id = 1;" | Out-Null

$agTok2 = (Api POST '/api/v1/agent/login' @{ username = 'admin'; password = 'admin123' }).Body.token
$gen = Api POST '/api/v1/agent/generate' -Token $agTok2 @{ card_type_id = 1; count = 1 }
Check '代理可生成卡密（前置）' ($gen.Status -eq 200 -and $gen.Body.cards -eq 1) ($gen.Body | ConvertTo-Json -Compress)
$newCard = [int](SqlScalar 'SELECT id FROM agent_card ORDER BY id DESC LIMIT 1;')
Check '拿到新卡 ID' ($newCard -gt 0) $newCard

$dis = Api POST '/api/v1/agent/cards/batch-action' -Token $agTok2 @{ ids = @($newCard); action = 'disable' }
Check '作废立刻退回余额' ([decimal]$dis.Body.refund -gt 0 -and $dis.Body.affected -eq 1) ($dis.Body | ConvertTo-Json -Compress)
Check '作废后余额回到生成前' ([math]::Abs([decimal]$dis.Body.balance - [decimal]$balBefore) -lt 0.02) "now=$($dis.Body.balance) before=$balBefore"

Api POST '/api/v1/admin/pricing' -Token $atok2 @{ base_price = 3.0; sync_agents = $false; note = 'smoke' } | Out-Null
$ena = Api POST '/api/v1/agent/cards/batch-action' -Token $agTok2 @{ ids = @($newCard); action = 'enable' }
Check '恢复按当前平台价扣费' ([decimal]$ena.Body.resume_cost -gt 0) ($ena.Body | ConvertTo-Json -Compress)
Check '涨价后恢复成本 ≥ 作废退款（不产生套利）' ([decimal]$ena.Body.resume_cost -ge [decimal]$dis.Body.refund) "resume=$($ena.Body.resume_cost) refund=$($dis.Body.refund)"

Api POST '/api/v1/admin/pricing' -Token $atok2 @{ base_price = [double]$priceBefore; sync_agents = $false; note = 'smoke-restore' } | Out-Null
Sql "UPDATE agent SET balance = $balBefore WHERE id = 1;" | Out-Null
Sql "UPDATE agent_card_type SET enabled = 0 WHERE id = 1;" | Out-Null
Check '收尾：余额与基准价复原' ([math]::Abs(([decimal](SqlScalar 'SELECT balance FROM agent WHERE id = 1;')) - [decimal]$balBefore) -lt 0.01) 'cleanup'

Section '15 代理层级（作者端=总代理，代理发展下级）'
$t0 = Api GET '/api/v1/admin/agents/tree' -Token $atok2
Check '总览树可读' ($t0.Status -eq 200 -and $t0.Body.total -ge 1) ($t0.Body | ConvertTo-Json -Compress)
$rootsBefore = [int]$t0.Body.root_count

# 作者端创建 → 必是总代理（parent_id 为空）
$rootName = "smokeroot$tag"
$mkRoot = Api POST '/api/v1/admin/agents' -Token $atok2 @{ username = $rootName; password = 'root123456'; discount = 0.5; unit_price = 0.5; balance = 200 }
Check '作者端创建的代理是总代理' ($mkRoot.Body.ok -eq $true -and $null -eq $mkRoot.Body.item.parent_id) ($mkRoot.Body | ConvertTo-Json -Compress)
$newRootId = [int]$mkRoot.Body.id
$newRootTok = (Api POST '/api/v1/agent/login' @{ username = $rootName; password = 'root123456' }).Body.token

# 总代理发展下级：价格必须高于自己
$me = Api GET '/api/v1/agent/me' -Token $newRootTok
$myPrice = [double]$me.Body.unit_price
$bad = Api POST '/api/v1/agent/sub-agents' -Token $newRootTok @{ username = "sublow$tag"; password = 'sub123456'; unit_price = ($myPrice * 0.5) }
Check '下级提卡价必须高于自己' ($bad.Status -eq 400) ($bad.Body | ConvertTo-Json -Compress)

$subName = "sub$tag"
$mkSub = Api POST '/api/v1/agent/sub-agents' -Token $newRootTok @{ username = $subName; password = 'sub123456'; unit_price = ($myPrice * 2) }
Check '总代理可发展下级' ($mkSub.Body.ok -eq $true -and [int]$mkSub.Body.parent_id -eq $newRootId) ($mkSub.Body | ConvertTo-Json -Compress)
$subId = [int]$mkSub.Body.id

$t1 = Api GET '/api/v1/admin/agents/tree' -Token $atok2
$node = @($t1.Body.roots) | Where-Object { $_.id -eq $newRootId } | Select-Object -First 1
Check '树里下级挂在总代理下' (@(@($node.children) | Where-Object { $_.id -eq $subId }).Count -ge 1) "children=$(@($node.children).Count)"
Check '新增总代理后根数量 +1' ([int]$t1.Body.root_count -eq $rootsBefore + 1) "now=$($t1.Body.root_count) before=$rootsBefore"

Section '16 充值限制与层级分账'
$subTok = (Api POST '/api/v1/agent/login' @{ username = $subName; password = 'sub123456' }).Body.token
$rc = Api POST '/api/v1/agent/recharge' -Token $subTok @{ code = 'SMOKE-RC-1' }
Check '分代理不能充值（403）' ($rc.Status -eq 403) ($rc.Body | ConvertTo-Json -Compress)

$balRootBefore = [decimal](Api GET '/api/v1/agent/me' -Token $newRootTok).Body.balance
$tf = Api POST "/api/v1/agent/sub-agents/$subId/transfer" -Token $newRootTok @{ amount = 100 }
Check '总代理给下级划拨成功' ($tf.Body.ok -eq $true) ($tf.Body | ConvertTo-Json -Compress)
Check '划拨扣总代理余额、加下级余额' ([math]::Abs([decimal]$tf.Body.balance - ([decimal]$balRootBefore - 100)) -lt 0.02 -and [decimal]$tf.Body.sub_balance -eq 100) "root=$($tf.Body.balance) sub=$($tf.Body.sub_balance)"

# 下级制卡 → 差价回流给总代理
$exe2 = 'F:\EServer-data\childApp\server\mysql-8.0\bin\mysql.exe'
Sql 'UPDATE agent_card_type SET enabled = 1 WHERE id = 1;' | Out-Null
$rootMid = [decimal](Api GET '/api/v1/agent/me' -Token $newRootTok).Body.balance
$gen = Api POST '/api/v1/agent/generate' -Token $subTok @{ card_type_id = 1; count = 1 }
Check '下级可以制卡' ($gen.Status -eq 200 -and $gen.Body.cards -eq 1) ($gen.Body | ConvertTo-Json -Compress)
$rootAfter = [decimal](Api GET '/api/v1/agent/me' -Token $newRootTok).Body.balance
$expectShare = ([double]$me.Body.unit_price) * 24
Check '下级制卡差价回流给上级' ([math]::Abs($rootAfter - $rootMid - [decimal]$expectShare) -lt 0.05) "diff=$($rootAfter - $rootMid) expect=$expectShare"
Sql 'UPDATE agent_card_type SET enabled = 0 WHERE id = 1;' | Out-Null

# 收尾
Sql "DELETE FROM agent_card WHERE agent_id = $subId;" | Out-Null
Sql "DELETE FROM agent_ledger WHERE agent_id IN ($subId, $newRootId);" | Out-Null
Sql "DELETE FROM agent WHERE id IN ($subId, $newRootId);" | Out-Null
$t9 = Api GET '/api/v1/admin/agents/tree' -Token $atok2
Check '收尾：测试代理已清除' ([int]$t9.Body.total -eq [int]$t0.Body.total) "now=$($t9.Body.total) before=$($t0.Body.total)"

Section '17 日志中心（10 类日志 + 发布登记）'
$typesRes = Api GET '/api/v1/admin/logs/types' -Token $atok2
Check '日志类型清单可读' ($typesRes.Status -eq 200 -and $typesRes.Body.items.Count -eq 10) ($typesRes.Body | ConvertTo-Json -Compress)

$allOk = $true
$detail = @()
foreach ($tp in @('system', 'agent', 'card', 'login', 'unbind', 'risk', 'trust', 'pricing', 'release', 'backup')) {
    # 注意：PowerShell 里 "$tp?page=..." 会把 "?page" 当变量名吃掉，必须用拼接
    $one = Api GET ('/api/v1/admin/logs/' + $tp + '?page=1&page_size=2') -Token $atok2
    if ($one.Status -ne 200 -or $null -eq $one.Body.items) { $allOk = $false; $detail += "$tp=fail" }
    else { $detail += "$tp=$($one.Body.total)" }
}
Check '10 类日志接口全部可读' $allOk ($detail -join ' ')

$sys = Api GET '/api/v1/admin/logs/system?page=1&page_size=2' -Token $atok2
Check '系统日志有数据且带审计字段' ($sys.Body.total -ge 1 -and $sys.Body.items[0].action) "total=$($sys.Body.total)"
$kw = Api GET '/api/v1/admin/logs/agent?page=1&page_size=5&keyword=card' -Token $atok2
Check '关键字过滤生效' ($kw.Status -eq 200) ($kw.Body | ConvertTo-Json -Compress)

# 发布登记（网盘渠道）+ 标记当前版本
$rel = Api POST '/api/v1/admin/logs/release' -Token $atok2 @{ version = "9.9.$tag"; channel = 'netdisk'; file_name = "Neptune-$tag.zip"; file_url = 'https://pan.example.com/s/smoke'; note = 'smoke 网盘渠道' }
Check '登记发布记录（网盘）' ($rel.Body.ok -eq $true) ($rel.Body | ConvertTo-Json -Compress)
$relId = [int]$rel.Body.id
$cur = Api POST "/api/v1/admin/logs/release/$relId/current" -Token $atok2 @{}
Check '可标记为当前线上版本' ($cur.Body.ok -eq $true) ($cur.Body | ConvertTo-Json -Compress)
$relList = Api GET '/api/v1/admin/logs/release?page=1&page_size=5' -Token $atok2
$mine = @($relList.Body.items) | Where-Object { $_.version -eq "9.9.$tag" } | Select-Object -First 1
Check '发布日志能查到该记录且标记为当前' ($mine -and [int]$mine.is_current -eq 1) ($mine | ConvertTo-Json -Compress)

# 备份日志（脚本跑过一次就有数据）
$bk = Api GET '/api/v1/admin/logs/backup?page=1&page_size=5' -Token $atok2
Check '备份日志可读（脚本写过记录）' ($bk.Status -eq 200) ($bk.Body | ConvertTo-Json -Compress)

Section '18 收尾清理（测试数据）'
Sql "DELETE FROM release_log WHERE version = '9.9.$tag';" | Out-Null
$relAfter = Api GET '/api/v1/admin/logs/release?page=1&page_size=50' -Token $atok2
$left = @($relAfter.Body.items) | Where-Object { $_.version -eq "9.9.$tag" }
Check '发布测试数据已清理' (-not $left) "left=$(@($left).Count)"

# ══ 汇总 ════════════════════════════════════════════════════
Write-Host ("`n===== PASS {0} / FAIL {1} =====" -f $script:pass, $script:fail) -ForegroundColor $(if ($script:fail) { 'Red' } else { 'Green' })
if ($script:fail -gt 0) { exit 1 }
