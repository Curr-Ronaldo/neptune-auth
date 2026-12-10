# 生成自有 CA + 叶子证书，并打印客户端要钉的 SPKI（P0-2）
#
# 用法（在仓库根目录）：
#   powershell -File deploy\gen-certs.ps1 -Domain auth.example.com
#
# 产出（deploy/certs/，已在 .gitignore 里排除 *.pem，但 ca.key/leaf.key 请自行确保不进库）：
#   ca.crt ca.key          10 年，客户端钉它的 SPKI
#   leaf.crt leaf.key      1 年，可随时重签，pin 不受影响
#   pins.txt               客户端 license_keys.hpp 要用的 pin 集合
#
# 需要 openssl 在 PATH 里（Git for Windows 自带：/usr/bin/openssl 或 mingw64/bin/openssl.exe）

param(
    [string]$Domain = 'auth.example.com',
    [string]$OutDir = "$PSScriptRoot\certs",
    [string]$OpenSsl = 'openssl'
)

$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Run([string[]]$argv) {
    & $OpenSsl @argv
    if ($LASTEXITCODE -ne 0) { throw "openssl 失败：$($argv -join ' ')" }
}

Write-Host "== 1/4 生成 CA（10 年）" -ForegroundColor Cyan
Run @('req', '-x509', '-newkey', 'rsa:4096', '-nodes', '-days', '3650',
      '-subj', '/CN=Neptune Auth CA/O=Neptune',
      '-keyout', "$OutDir\ca.key", '-out', "$OutDir\ca.crt")

Write-Host "== 2/4 生成叶子 CSR（$Domain）" -ForegroundColor Cyan
Run @('req', '-newkey', 'rsa:2048', '-nodes',
      '-subj', "/CN=$Domain",
      '-keyout', "$OutDir\leaf.key", '-out', "$OutDir\leaf.csr")

Write-Host "== 3/4 用 CA 签叶子（365 天）" -ForegroundColor Cyan
# subjectAltName 必须有，否则 WinHTTP 的域名校验会失败
$ext = New-TemporaryFile
Set-Content -Path $ext -Value "subjectAltName=DNS:$Domain" -Encoding ASCII
Run @('x509', '-req', '-in', "$OutDir\leaf.csr",
      '-CA', "$OutDir\ca.crt", '-CAkey', "$OutDir\ca.key", '-CAcreateserial',
      '-days', '365', '-extfile', $ext, '-out', "$OutDir\leaf.crt")
Remove-Item $ext -Force

Write-Host "== 4/4 计算 SPKI 指纹（客户端 pin 用这个，不是证书指纹）" -ForegroundColor Cyan
function SpkiPin([string]$crt) {
    $der = & $OpenSsl x509 -in $crt -pubkey -noout |
        & $OpenSsl pkey -pubin -outform der 2>$null
    # PowerShell 管道会破坏二进制，改用两条临时文件最稳
    $pub = "$env:TEMP\np_pub.pem"
    & $OpenSsl x509 -in $crt -pubkey -noout | Set-Content -Path $pub -Encoding ASCII
    $derFile = "$env:TEMP\np_pub.der"
    & $OpenSsl pkey -pubin -in $pub -outform der -out $derFile
    $hash = & $OpenSsl dgst -sha256 -binary $derFile | Out-String
    # 再走一次 base64（用 .NET 处理，避免管道符丢失字节）
    $bytes = [System.IO.File]::ReadAllBytes($derFile)
    $sha = [System.Security.Cryptography.SHA256]::Create()
    try { $b64 = [Convert]::ToBase64String($sha.ComputeHash($bytes)) } finally { $sha.Dispose() }
    Remove-Item $pub, $derFile -Force -ErrorAction SilentlyContinue
    return "sha256/$b64"
}

$pinCa = SpkiPin "$OutDir\ca.crt"
$pinLeaf = SpkiPin "$OutDir\leaf.crt"

$lines = @(
    "# 客户端 license_keys.hpp 用：钉 CA 的 SPKI（推荐）",
    "$pinCa",
    "",
    "# 备选：只钉叶子（续期会变，不建议）",
    "$pinLeaf"
)
$lines | Set-Content -Path "$OutDir\pins.txt" -Encoding UTF8

Write-Host "`nCA SPKI pin（写进客户端）：" -ForegroundColor Green
Write-Host "  $pinCa" -ForegroundColor Green
Write-Host "`n已写入 $OutDir\pins.txt"
Write-Host "提醒：ca.key 不要进版本库、不要上传到任何地方；丢了就无法再签新叶子。" -ForegroundColor Yellow
