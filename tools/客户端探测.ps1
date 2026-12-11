# 客户端验证接口手工调用工具（自动带请求签名 + 验响应签名）
#
# 用法：
#   .\client_probe.ps1 -Action info
#   .\client_probe.ps1 -Action register -Username yg -Password yg123456
#   .\client_probe.ps1 -Action login    -Username yg -Password yg123456
#   .\client_probe.ps1 -Action heartbeat -Session <session_id> -Hwid <hwid>
#   .\client_probe.ps1 -Action redeem   -Username yg -Password yg123456 -Code ABC-123
#
# 说明：服务端 sign.enabled=true，所以每个请求都要 X-Np-Hwid/Ts/Seq/Sig；
#      login/redeem/改密需要先取 challenge 拿 nonce。

param(
    [ValidateSet('info', 'register', 'login', 'heartbeat', 'redeem', 'challenge')]
    [string]$Action = 'info',
    [string]$Username = '',
    [string]$Password = '',
    [string]$Code = '',
    [string]$Session = '',
    [string]$Hwid = 'PROBE-HWID-0001',
    [string]$BaseUrl = 'http://127.0.0.1:8081/api/v1/client',
    [string]$Secret = 'neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c'
)

$ErrorActionPreference = 'Stop'

function Sha256Hex([byte[]]$data) {
    $h = [System.Security.Cryptography.SHA256]::Create()
    try { (($h.ComputeHash($data)) | ForEach-Object { $_.ToString('x2') }) -join '' } finally { $h.Dispose() }
}

function HmacHex([string]$key, [string]$text) {
    $mac = [System.Security.Cryptography.HMACSHA256]::new()
    $mac.Key = [Text.Encoding]::UTF8.GetBytes($key)
    try { (($mac.ComputeHash([Text.Encoding]::UTF8.GetBytes($text))) | ForEach-Object { $_.ToString('x2') }) -join '' } finally { $mac.Dispose() }
}

# 全局 seq：同一个 hwid 必须单调递增
$script:seq = [int][DateTimeOffset]::UtcNow.ToUnixTimeSeconds()

function Call([string]$Method, [string]$Path, [string]$Body = '', [string]$Nonce = '') {
    $script:seq++
    $ts = [string][int][DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $canonPath = $Path.Split([char]63)[0]        # canonical 不带 ?query
    $canon = @($Method, $canonPath, $ts, [string]$script:seq, $Nonce,
               (Sha256Hex ([Text.Encoding]::UTF8.GetBytes($Body)))) -join "`n"
    $sig = HmacHex $Secret $canon

    $req = [System.Net.HttpWebRequest]::Create("$BaseUrl$Path")
    $req.Method = $Method
    $req.Timeout = 10000
    $req.Headers.Add('X-Np-Hwid', $Hwid)
    $req.Headers.Add('X-Np-Ts', $ts)
    $req.Headers.Add('X-Np-Seq', [string]$script:seq)
    $req.Headers.Add('X-Np-Sig', $sig)
    if ($Nonce -ne '') { $req.Headers.Add('X-Np-Nonce', $Nonce) }

    if ($Method -ne 'GET') {
        $bytes = [Text.Encoding]::UTF8.GetBytes($Body)
        $req.ContentType = 'application/json; charset=utf-8'
        $req.ContentLength = $bytes.Length
        $s = $req.GetRequestStream(); $s.Write($bytes, 0, $bytes.Length); $s.Close()
    }

    $resp = $null
    try { $resp = $req.GetResponse() } catch [System.Net.WebException] { $resp = $_.Exception.Response }
    $status = if ($resp) { [int]$resp.StatusCode } else { 0 }
    $text = ''
    if ($resp) {
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8)
        $text = $sr.ReadToEnd(); $sr.Close()
    }

    $signed = $false
    if ($resp) {
        $rts = $resp.Headers['X-Np-Ts']
        $rsig = $resp.Headers['X-Np-Sign']
        if ($rts -and $rsig) { $signed = $true }
    }

    [pscustomobject]@{ Status = $status; Body = $text; HasSign = $signed }
}

function Get-Nonce {
    $hw = [System.Uri]::EscapeDataString($Hwid)
    $r = Call 'GET' "/challenge?hwid=$hw"
    $obj = $r.Body | ConvertFrom-Json -EA SilentlyContinue
    return $obj.nonce_id
}

switch ($Action) {
    'info' {
        $r = Call 'GET' '/version'
        "[version] status=$($r.Status) 响应带签名=$($r.HasSign)"
        $r.Body
    }
    'challenge' {
        $r = Call 'GET' "/challenge?hwid=$([System.Uri]::EscapeDataString($Hwid))"
        "[challenge] status=$($r.Status)"
        $r.Body
    }
    'register' {
        if (-not $Username -or -not $Password) { throw '需要 -Username 与 -Password' }
        $body = @{ username = $Username; password = $Password; hwid = $Hwid } | ConvertTo-Json -Compress
        $r = Call 'POST' '/register' $body
        "[register] status=$($r.Status)"
        $r.Body
    }
    'login' {
        if (-not $Username -or -not $Password) { throw '需要 -Username 与 -Password' }
        $nonce = Get-Nonce
        if (-not $nonce) { throw '取 challenge 失败' }
        $body = @{ username = $Username; password = $Password; hwid = $Hwid } | ConvertTo-Json -Compress
        $r = Call 'POST' '/login' $body $nonce
        "[login] status=$($r.Status) 响应带签名=$($r.HasSign)"
        $r.Body
    }
    'heartbeat' {
        if (-not $Session) { throw '需要 -Session <session_id>' }
        $body = @{ session_id = $Session; hwid = $Hwid } | ConvertTo-Json -Compress
        $r = Call 'POST' '/heartbeat' $body
        "[heartbeat] status=$($r.Status) 响应带签名=$($r.HasSign)"
        $r.Body
    }
    'redeem' {
        if (-not $Code) { throw '需要 -Code <卡密>' }
        $nonce = Get-Nonce
        $body = @{ code = $Code; machine_code = $Hwid } | ConvertTo-Json -Compress
        $r = Call 'POST' '/redeem' $body $nonce
        "[redeem] status=$($r.Status)"
        $r.Body
    }
}
