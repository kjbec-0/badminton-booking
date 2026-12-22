<#
.SYNOPSIS
  在本地 MySQL 8.0（默认 127.0.0.1:3306）执行 sql/init.sql 建库建表并写入示例数据。
  若检测到旧版表结构（缺少 active_flag 生成列），自动执行 sql/migrate_001_cancel_rebook.sql。

  密码来源（优先级）：.env 中的 MYSQL_PASSWORD > 环境变量 > 交互式安全输入。
#>
param(
    [string]$MySql = "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe"
)

$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot "_common.ps1")
Ensure-MySqlEnv $root

if (-not (Test-Path $MySql)) { throw "找不到 mysql.exe：$MySql" }
$env:MYSQL_PWD = $env:MYSQL_PASSWORD   # mysql 客户端通过环境变量读取密码，避免出现在命令行
$base = "`"$MySql`" -h $($env:MYSQL_HOST) -P $($env:MYSQL_PORT) -u $($env:MYSQL_USER) --default-character-set=utf8mb4"

function Invoke-SqlFile([string]$file) {
    # 用 cmd 重定向读取文件，保证 UTF-8 中文注释/示例数据字节级无损
    cmd.exe /c "$base < `"$file`""
    if ($LASTEXITCODE -ne 0) { throw "执行失败：$file" }
}

Write-Host "[1/3] 执行 sql/init.sql ..." -ForegroundColor Cyan
Invoke-SqlFile (Join-Path $root "sql\init.sql")

Write-Host "[2/3] 检查表结构（唯一约束是否支持取消后重订）..." -ForegroundColor Cyan
$col = cmd.exe /c "$base -N -B -e `"SHOW COLUMNS FROM $($env:MYSQL_DB).tb_booking_order_item LIKE 'active_flag'`""
if (-not $col) {
    Write-Host "  检测到旧版表结构，执行 migrate_001_cancel_rebook.sql" -ForegroundColor Yellow
    Invoke-SqlFile (Join-Path $root "sql\migrate_001_cancel_rebook.sql")
} else {
    Write-Host "  已是新版结构（active_flag 生成列存在）" -ForegroundColor Green
}

Write-Host "[3/3] 校验数据 ..." -ForegroundColor Cyan
cmd.exe /c "$base -t -e `"SELECT (SELECT COUNT(*) FROM tb_venue) venues, (SELECT COUNT(*) FROM tb_court_slot) slots, (SELECT COUNT(*) FROM tb_feed_post) feeds;`" $($env:MYSQL_DB)"
Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
Write-Host "数据库初始化完成。" -ForegroundColor Green
