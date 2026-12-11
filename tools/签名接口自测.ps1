# 签名链路自测（P0-1）
#
# 需要把后端以"签名开启"的方式跑起来：
#   java -jar target\neptune-auth-1.0.0.jar --server.port=8082 ^
#        --neptune.auth.sign.enabled=true --neptune.auth.sign.response-enabled=false
#
# 用法：powershell -File tools\auth_sign_smoke.ps1
# 本文件必须带 UTF-8 BOM（PS 5.1 按 GBK 读无 BOM 的 UTF-8 会解析崩）。

param(
    [string]$BaseUrl = 'http://127.0.0.1:8082',
    [string]$Secret  = 'neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c',
    [string]$MysqlExe = 'F:\EServer-data\childApp\server\mysql-8.0\bin\mysql.exe',
    [string]$Db = 'neptune_auth'
)

$ErrorActionPreference = 'Stop'
$script:pass = 0
$script:fail = 0
$tag = Get-Date -Format 'HHmmss'

function Sha256Hex([byte[]]$bytes) {
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { return (($sha.ComputeHash($bytes)) | ForEach-Object { $_.ToString('x2') }) -join '' }
    finally { $sha.Dispose() }
}

function HmacHex([string]$key, [string]$text) {
    $mac = [System.Security.Cryptography.HMACSHA256]::new([Text.Encoding]::UTF8.GetBytes($key))
    try {
        return (($mac.ComputeHash([Text.Encoding]::UTF8.GetBytes($text))) | ForEach-Object { $_.ToString('x2') }) -join ''
    } finally { $mac.Dispose() }
}

function Canonical([string]$method, [string]$path, [string]$ts, [string]$seq, [string]$nonce, [byte[]]$body) {
    return ($method, $path, $ts, $seq, $nonce, (Sha256Hex $body)) -join "`n"
}

# ── 发请求（可签名 / 可故意破坏）──────────────────────────────
function Call {
    param(
        [string]$Method, [string]$Path, [string]$Body = '',
        [string]$Hwid = '', [string]$Seq = '0', [string]$Nonce = '',
        [switch]$NoSig, [switch]$BadSig, [string]$TsOverride, [string]$SignBody
    )
    $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
    $ts = if ($TsOverride) { $TsOverride } else { [string][int][DateTimeOffset]::UtcNow.ToUnixTimeSeconds() }
    $url = "$BaseUrl$Path"
    try {
        $req = [System.Net.HttpWebRequest]::Create($url)
        $req.Method = $Method
        $req.Timeout = 15000
        if (-not $NoSig) {
            $canonPath = $Path.Split([char]63)[0]   # canonical 的 PATH 不含查询串（与服务端 requestURI 一致）
            $signBytes = $bytes
            if ($SignBody) { $signBytes = [Text.Encoding]::UTF8.GetBytes($SignBody) }   # 允许"签 A 发 B"
            $sig = HmacHex $Secret (Canonical $Method $canonPath $ts $Seq $Nonce $signBytes)
            if ($BadSig) { $sig = ('0' * 64) }
            $req.Headers.Add('X-Np-Ts', $ts)
            $req.Headers.Add('X-Np-Seq', $Seq)
            $req.Headers.Add('X-Np-Hwid', $Hwid)
            if ($Nonce -ne '') { $req.Headers.Add('X-Np-Nonce', $Nonce) }
            $req.Headers.Add('X-Np-Sig', $sig)
        }
        if ($Method -ne 'GET') {
            $req.ContentType = 'application/json; charset=utf-8'
            $req.ContentLength = $bytes.Length
            $s = $req.GetRequestStream(); $s.Write($bytes, 0, $bytes.Length); $s.Close()
        }
        $resp = $null
        try { $resp = $req.GetResponse() } catch [System.Net.WebException] { $resp = $_.Exception.Response }
        if (-not $resp) { return @{ Status = 0; Body = @{ error = 'no response' } } }
        $status = [int]$resp.StatusCode
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8)
        $text = $sr.ReadToEnd(); $sr.Close(); $resp.Close()
        $parsed = $null
        try { $parsed = $text | ConvertFrom-Json } catch { $parsed = New-Object psobject -Property @{ raw = $text } }
        return @{ Status = $status; Body = $parsed }
    } catch {
        return @{ Status = 0; Body = New-Object psobject -Property @{ error = $_.Exception.Message } }
    }
}

function Check([string]$Name, [bool]$Ok, [string]$Detail = '') {
    if ($Ok) { $script:pass++; Write-Host ("  [PASS] {0}" -f $Name) -ForegroundColor Green }
    else { $script:fail++; Write-Host ("  [FAIL] {0}  {1}" -f $Name, $Detail) -ForegroundColor Red }
}

function Section([string]$T) { Write-Host "`n== $T" -ForegroundColor Cyan }

# ── 准备 ─────────────────────────────────────────────────────
# mysql 会把密码警告写到 stderr，在 Stop 模式下会被当成终止错误，局部放开并过滤
function Mysql([string]$Query) {
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & $MysqlExe -h 127.0.0.1 -u root -proot --default-character-set=utf8mb4 -N -e "USE $Db; $Query" 2>&1
        return @($out | Where-Object { $_ -isnot [System.Management.Automation.ErrorRecord] })
    } finally { $ErrorActionPreference = $old }
}

$typeId = (Mysql "SELECT id FROM agent_card_type ORDER BY id LIMIT 1;" | Select-Object -First 1)
$typeId = "$typeId".Trim()
$card = "SIGN-$tag"
Mysql "INSERT INTO agent_card (card_type_id,agent_id,code,status,batch_id,duration_days,unit_price,points_cost,machine_code,redeemed_count,create_by) VALUES ($typeId,1,'$card','unused','sign',30,2.0,30,'',0,'smoke');" | Out-Null

$user = "sign$tag"
$hwid = ("A" * 32) + $tag + ("B" * 24)      # 64 位十六进制风格的指纹
$pwd = 'sign123456'
function Body-Json($obj) { return ($obj | ConvertTo-Json -Compress) }

Section "0 准备"
"账号 $user / 指纹 $($hwid.Substring(0,16))… / 卡 $card"

Section "1 无签名 / 错签名 / 时间戳"
$r1 = Call -Method 'GET' -Path '/api/v1/client/version' -NoSig
Check '缺签名头 → sig_missing' ($r1.Status -eq 401 -and $r1.Body.code -eq 'sig_missing') ($r1.Body | ConvertTo-Json -Compress)

$r2 = Call -Method 'GET' -Path '/api/v1/client/version' -Hwid $hwid -Seq '1' -BadSig
Check '错签名 → sig_bad' ($r2.Status -eq 401 -and $r2.Body.code -eq 'sig_bad') ($r2.Body | ConvertTo-Json -Compress)

$r3 = Call -Method 'GET' -Path '/api/v1/client/version' -Hwid $hwid -Seq '2' -TsOverride '1000'
Check '时间戳超窗 → ts_skew' ($r3.Status -eq 401 -and $r3.Body.code -eq 'ts_skew') ($r3.Body | ConvertTo-Json -Compress)

Section "2 注册（签名，无需 nonce）"
$reg = Call -Method 'POST' -Path '/api/v1/client/register' -Hwid $hwid -Seq '3' `
    -Body (Body-Json @{ username = $user; password = $pwd; hwid = $hwid; card = $card })
Check '签名注册成功' ($reg.Body.ok -eq $true) ($reg.Body | ConvertTo-Json -Compress)

Section "3 挑战应答"
$login_path = '/api/v1/client/login'
$noNonce = Call -Method 'POST' -Path $login_path -Hwid $hwid -Seq '4' `
    -Body (Body-Json @{ username = $user; password = $pwd; hwid = $hwid })
Check 'login 缺 nonce → nonce_required' ($noNonce.Status -eq 401 -and $noNonce.Body.code -eq 'nonce_required') ($noNonce.Body | ConvertTo-Json -Compress)

$ch = Call -Method 'GET' -Path "/api/v1/client/challenge?hwid=$hwid&seq=5" -Hwid $hwid -Seq '5'
Check '取 challenge 成功' ($ch.Body.nonce_id -and $ch.Body.challenge) ($ch.Body | ConvertTo-Json -Compress)
$nonce = $ch.Body.nonce_id

$loginBody = Body-Json @{ username = $user; password = $pwd; hwid = $hwid }
$login = Call -Method 'POST' -Path $login_path -Hwid $hwid -Seq '6' -Nonce $nonce -Body $loginBody
Check '带 nonce 签名登录成功' ($login.Body.ok -eq $true) ($login.Body | ConvertTo-Json -Compress)

$replay = Call -Method 'POST' -Path $login_path -Hwid $hwid -Seq '7' -Nonce $nonce -Body $loginBody
Check '同一 nonce 重放 → nonce_used/unknown' ($replay.Status -eq 401 -and @('nonce_used','nonce_unknown') -contains $replay.Body.code) ($replay.Body | ConvertTo-Json -Compress)

Section "4 序号单调"
$hb = Call -Method 'POST' -Path '/api/v1/client/heartbeat' -Hwid $hwid -Seq '8' `
    -Body (Body-Json @{ session_id = $login.Body.session_id; hwid = $hwid })
Check '心跳签名成功' ($hb.Status -eq 200) ($hb.Body | ConvertTo-Json -Compress)

$regress = Call -Method 'POST' -Path '/api/v1/client/heartbeat' -Hwid $hwid -Seq '6' `
    -Body (Body-Json @{ session_id = $login.Body.session_id; hwid = $hwid })
Check '序号回退 → seq_regress' ($regress.Status -eq 401 -and $regress.Body.code -eq 'seq_regress') ($regress.Body | ConvertTo-Json -Compress)

Section "5 改包检测"
$tampered = Body-Json @{ session_id = $login.Body.session_id; hwid = 'OTHER-HWID-64HEX' }
$t = Call -Method 'POST' -Path '/api/v1/client/heartbeat' -Hwid $hwid -Seq '9' -Body $tampered -SignBody (Body-Json @{ session_id = $login.Body.session_id; hwid = $hwid })
Check '改 body 不改签名 → sig_bad' ($t.Status -eq 401 -and $t.Body.code -eq 'sig_bad') ($t.Body | ConvertTo-Json -Compress)

Write-Host ("`n===== PASS {0} / FAIL {1} =====" -f $script:pass, $script:fail) -ForegroundColor $(if ($script:fail) { 'Red' } else { 'Green' })
if ($script:fail -gt 0) { exit 1 }
