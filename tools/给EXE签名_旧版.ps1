# EXE 代码签名（Authenticode）—— 让「属性 → 数字签名」显示 Neptune Software
#
# 三种模式：
#   1) 自签（默认）：生成与正版同名的自签证书 → 签名 → 可选装进本机信任库
#        powershell -File tools\sign_release.ps1 -Target "path\to\Neptune.exe"
#        powershell -File tools\sign_release.ps1 -Target ... -InstallTrust   # 需管理员
#   2) 用 pfx 里的正式证书
#        powershell -File tools\sign_release.ps1 -Target ... -Mode Pfx -PfxPath .\cert.pfx -PfxPassword xxx
#   3) 用本机证书存储里已有的证书
#        powershell -File tools\sign_release.ps1 -Target ... -Mode Store -Thumbprint ABCDEF...
#
# 说明：
#   · 时间戳默认走 DigiCert（与正版一致），失败自动换备选 TSA
#   · 自签证书只能"防篡改 + 属性页显示名字"；SmartScreen 仍会拦，除非买 OV/EV
#   · 私钥（自签模式）会落在当前用户证书存储 + 导出的 pfx，务必自己备份

param(
    [Parameter(Mandatory = $true)][string]$Target,
    [ValidateSet('SelfSigned', 'Pfx', 'Store')][string]$Mode = 'SelfSigned',
    [string]$Subject = 'CN=Neptune Software, O=Neptune, C=CN, L=Shang Hai, S=Shang Hai',
    [string]$PfxPath,
    [string]$PfxPassword,
    [string]$Thumbprint,
    [string]$PfxOutDir,
    [switch]$InstallTrust,
    [string]$SigntoolPath
)

$ErrorActionPreference = 'Stop'

if (-not $PfxOutDir) {
    $scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
    if (-not $scriptDir) { $scriptDir = (Get-Location).Path }
    $PfxOutDir = Join-Path $scriptDir '..\backend\keys'
}

# ── 0. 定位 signtool ──────────────────────────────────────────────
if (-not $SigntoolPath) {
    $kits = Get-ChildItem 'C:\Program Files (x86)\Windows Kits\10\bin' -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending
    foreach ($k in $kits) {
        $p = Join-Path $k.FullName 'x64\signtool.exe'
        if (Test-Path $p) { $SigntoolPath = $p; break }
    }
}
if (-not $SigntoolPath -or -not (Test-Path $SigntoolPath)) {
    throw '找不到 signtool.exe，请装 Windows SDK 或用 -SigntoolPath 指定'
}
Write-Host "signtool : $SigntoolPath" -ForegroundColor DarkGray

# ── 1. 校验目标 ───────────────────────────────────────────────────
if (-not (Test-Path $Target)) { throw "文件不存在：$Target" }
$file = Get-Item $Target
Write-Host "目标文件 : $($file.FullName)  ($([math]::Round($file.Length/1MB,2)) MB)" -ForegroundColor DarkGray

# ── 2. 准备签名证书 ───────────────────────────────────────────────
$signArgs = @()
switch ($Mode) {
    'SelfSigned' {
        Write-Host "`n[1/3] 生成自签代码签名证书（同名正版主体）" -ForegroundColor Cyan
        # 复用已存在的同名证书，避免每次都新建
        $existing = Get-ChildItem Cert:\CurrentUser\My |
                    Where-Object { $_.Subject -eq $Subject -and $_.HasPrivateKey } |
                    Sort-Object NotAfter -Descending | Select-Object -First 1
        if ($existing) {
            $cert = $existing
            Write-Host "  复用已有证书：$($cert.Thumbprint)" -ForegroundColor Yellow
        } else {
            $cert = New-SelfSignedCertificate `
                -Type CodeSigningCert `
                -Subject $Subject `
                -KeyUsage DigitalSignature `
                -KeyLength 2048 -HashAlgorithm SHA256 `
                -KeyExportPolicy Exportable `
                -CertStoreLocation Cert:\CurrentUser\My `
                -NotAfter (Get-Date).AddYears(10)
            Write-Host "  新建证书：$($cert.Thumbprint)" -ForegroundColor Green
        }
        Write-Host "  Subject : $($cert.Subject)"
        Write-Host "  有效期  : $($cert.NotBefore.ToString('yyyy-MM-dd')) → $($cert.NotAfter.ToString('yyyy-MM-dd'))"

        # 导出 cer（发出去让别人信任）+ pfx（自己备份私钥）
        New-Item -ItemType Directory -Force -Path $PfxOutDir | Out-Null
        $cerOut = Join-Path $PfxOutDir 'neptune-codesign.cer'
        $pfxOut = Join-Path $PfxOutDir 'neptune-codesign.pfx'
        Export-Certificate -Cert $cert -FilePath $cerOut -Force | Out-Null
        if (-not $PfxPassword) { $PfxPassword = 'Neptune@2026' }
        $sec = ConvertTo-SecureString $PfxPassword -AsPlainText -Force
        Export-PfxCertificate -Cert $cert -FilePath $pfxOut -Password $sec -Force | Out-Null
        Write-Host "  已导出  : $cerOut" -ForegroundColor DarkGray
        Write-Host "  已导出  : $pfxOut  (密码 $PfxPassword，请备份)" -ForegroundColor DarkGray

        if ($InstallTrust) {
            Write-Host "`n[1.5/3] 导入本机信任（需管理员）" -ForegroundColor Cyan
            certutil -addstore -f Root $cerOut | Out-Null
            certutil -addstore -f TrustedPublisher $cerOut | Out-Null
            Write-Host "  已加入「受信任的根证书颁发机构」+「受信任的发布者」" -ForegroundColor Green
        }
        $signArgs = @('sign', '/fd', 'sha256', '/f', $pfxOut, '/p', $PfxPassword)
    }
    'Pfx' {
        if (-not $PfxPath -or -not (Test-Path $PfxPath)) { throw "缺少 -PfxPath 或文件不存在" }
        Write-Host "`n[1/3] 使用 pfx 证书：$PfxPath" -ForegroundColor Cyan
        $signArgs = @('sign', '/fd', 'sha256', '/f', (Resolve-Path $PfxPath).Path)
        if ($PfxPassword) { $signArgs += @('/p', $PfxPassword) }
    }
    'Store' {
        if (-not $Thumbprint) { throw "缺少 -Thumbprint" }
        Write-Host "`n[1/3] 使用本机证书：$Thumbprint" -ForegroundColor Cyan
        $signArgs = @('sign', '/fd', 'sha256', '/sha1', $Thumbprint)
    }
}

# ── 3. 签名（带时间戳，失败换备选 TSA）────────────────────────────
Write-Host "`n[2/3] 签名（SHA-256 + 时间戳）" -ForegroundColor Cyan
$tsaList = @(
    'http://timestamp.digicert.com',
    'http://timestamp.sectigo.com',
    'http://timestamp.acs.microsoft.com'
)
$signed = $false
foreach ($tsa in $tsaList) {
    $args = $signArgs + @('/tr', $tsa, '/td', 'sha256', '/v', $file.FullName)
    Write-Host "  尝试时间戳：$tsa"
    $out = & $SigntoolPath @args 2>&1
    if ($LASTEXITCODE -eq 0) {
        Write-Host "  签名成功（$tsa）" -ForegroundColor Green
        $signed = $true
        break
    } else {
        Write-Host "  失败：$(($out | Select-Object -Last 3) -join ' | ')" -ForegroundColor Yellow
    }
}
if (-not $signed) { throw '所有时间戳服务器都失败，签名未完成' }

# ── 4. 校验并打印结果 ────────────────────────────────────────────
Write-Host "`n[3/3] 校验签名" -ForegroundColor Cyan
$sig = Get-AuthenticodeSignature $file.FullName
$statusColor = if ($sig.Status -eq 'Valid') { 'Green' } else { 'Yellow' }
Write-Host "  Status      : $($sig.Status)" -ForegroundColor $statusColor
Write-Host "  签名者      : $($sig.SignerCertificate.Subject)"
Write-Host "  指纹        : $($sig.SignerCertificate.Thumbprint)"
Write-Host "  摘要算法    : $($sig.SignatureType)"

Write-Host "`n属性 → 数字签名 里应显示：" -ForegroundColor Cyan
Write-Host "  签名者姓名 : Neptune Software"
Write-Host "  摘要算法   : sha256"
Write-Host "  时间戳     : （TSA 返回的时间）"

if ($Mode -eq 'SelfSigned' -and $sig.Status -ne 'Valid') {
    Write-Host "`n注意：当前状态不是 Valid —— 说明本机还没信任这张自签证书。" -ForegroundColor Yellow
    Write-Host "  装信任：powershell -File tools\sign_release.ps1 -Target `"$($file.FullName)`" -InstallTrust" -ForegroundColor Yellow
    Write-Host "  撤销  ：certutil -delstore Root <指纹>" -ForegroundColor DarkGray
}

Write-Host "`n提醒：自签名的 SmartScreen/杀软拦截依旧存在，只有 OV/EV 证书才解决。" -ForegroundColor DarkGray
