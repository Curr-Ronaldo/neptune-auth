# 数据库备份 + 写 backup_log（备份日志页会显示）
#
# 用法：
#   powershell -File tools\backup_db.ps1
#   powershell -File tools\backup_db.ps1 -Tag scheduled
#   powershell -File tools\backup_db.ps1 -Tag pre-migrate -OutDir D:\backup
#
# 产物：<OutDir>\<库名>-<yyyyMMdd-HHmmss>.sql
# 日志：写入 neptune_auth.backup_log（文件名 / 大小 / 方式 / 结果 / 说明）
#   → 作者端「日志中心 → 备份日志」可见

param(
    [string]$OutDir = "$PSScriptRoot\..\backend\_dbdump",
    [string]$Tag = 'manual',
    [string]$Db = 'neptune_auth',
    [string]$DbHost = '127.0.0.1',
    [string]$DbUser = 'root',
    [string]$DbPass = 'root',
    [string]$MysqlBin = 'F:\EServer-data\childApp\server\mysql-8.0\bin'
)

$ErrorActionPreference = 'Stop'
$dumpExe = Join-Path $MysqlBin 'mysqldump.exe'
$mysqlExe = Join-Path $MysqlBin 'mysql.exe'
foreach ($exe in @($dumpExe, $mysqlExe)) {
    if (-not (Test-Path $exe)) { throw "找不到 $exe（用 -MysqlBin 指定 MySQL bin 目录）" }
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$fileName = "$Db-$stamp.sql"
$filePath = Join-Path $OutDir $fileName

$result = 'ok'
$message = ''
$size = 0

try {
    # 用 Start-Process 直接重定向到文件：既保留原始字节（不会被 Out-File 转码），
    # 也不会因为 mysqldump 往 stderr 打密码警告而被 $ErrorActionPreference='Stop' 当成异常。
    $errFile = Join-Path $OutDir "dump-$stamp.err"
    $args = @(
        "--host=$DbHost", "--user=$DbUser", "--password=$DbPass",
        '--single-transaction', '--routines', '--events', '--default-character-set=utf8mb4', $Db
    )
    $proc = Start-Process -FilePath $dumpExe -ArgumentList $args -NoNewWindow -Wait -PassThru `
        -RedirectStandardOutput $filePath -RedirectStandardError $errFile
    if ($proc.ExitCode -ne 0) {
        $err = if (Test-Path $errFile) { (Get-Content $errFile -Raw) } else { '' }
        throw "mysqldump 退出码 $($proc.ExitCode)：$($err.Trim())"
    }
    Remove-Item $errFile -Force -ErrorAction SilentlyContinue
    $size = (Get-Item $filePath).Length
    $message = "备份完成 $([math]::Round($size / 1KB, 1)) KB"
} catch {
    $result = 'fail'
    $message = "备份失败：$($_.Exception.Message)"
    Write-Host $message -ForegroundColor Red
}

# 写日志表（失败也要记一条，方便在页面上发现备份挂掉）
$esc = $message.Replace("'", "''")
$sql = "INSERT INTO backup_log (file_name, file_size, db_name, mode, result, message, operator) " +
       "VALUES ('$fileName', $size, '$Db', '$Tag', '$result', '$esc', 'script');"
$old = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    & $mysqlExe --host=$DbHost --user=$DbUser --password=$DbPass --default-character-set=utf8mb4 -e "USE $Db; $sql" 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Host '警告：backup_log 写入失败（不影响备份文件）' -ForegroundColor Yellow }
} finally {
    $ErrorActionPreference = $old
}

if ($result -eq 'ok') {
    Write-Host "备份完成：$filePath" -ForegroundColor Green
    Write-Host "已在「日志中心 → 备份日志」记录（$Tag / ok）"
    exit 0
} else {
    Write-Host "备份失败，已记录日志：$message" -ForegroundColor Red
    exit 1
}
