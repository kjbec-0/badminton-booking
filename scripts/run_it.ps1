<#
.SYNOPSIS
  运行需要本机 MySQL(3306) + Redis(6379) 的全上下文集成测试（*IT）。
  MySQL 密码来自 .env 或交互式安全输入，只存在于当前进程环境变量。
.EXAMPLE
  .\scripts\run_it.ps1
#>
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
. (Join-Path $PSScriptRoot "_common.ps1")
Ensure-MySqlEnv $root

if (-not (Test-NetConnection 127.0.0.1 -Port 6379 -WarningAction SilentlyContinue).TcpTestSucceeded) {
    throw "Redis 未运行，请先执行 scripts\start_local_redis.ps1"
}

$mvnBin = "C:\Java_Resume_Projects\_tools\apache-maven-3.9.16\bin"
if ($env:Path -notlike "*$mvnBin*") { $env:Path = "$mvnBin;$env:Path" }
$env:RUN_IT = "1"
Push-Location $root
try {
    mvn -o -B "-Dtest=*IT" "-Dsurefire.failIfNoSpecifiedTests=false" test
} finally {
    Pop-Location
    Remove-Item Env:RUN_IT -ErrorAction SilentlyContinue
}
