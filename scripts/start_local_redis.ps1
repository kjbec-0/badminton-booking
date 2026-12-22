<#
.SYNOPSIS
  启动本地便携版 Redis 7.2.7（无需 Docker / WSL2），供 Spring Boot 联调与压测使用。

.EXAMPLE
  .\scripts\start_local_redis.ps1            # 后台启动并等待 PING 成功
  .\scripts\start_local_redis.ps1 -Stop      # 停止由本脚本启动的 Redis
#>
param(
    [string]$RedisHome = "C:\Java_Resume_Projects\_tools\redis-7.2.7\Redis-7.2.7-Windows-x64-msys2",
    [int]$Port = 6379,
    [switch]$Stop
)

$ErrorActionPreference = "Stop"
$server = Join-Path $RedisHome "redis-server.exe"
$cli    = Join-Path $RedisHome "redis-cli.exe"
$runDir = Join-Path (Split-Path $PSScriptRoot -Parent) "logs"
$pidFile = Join-Path $runDir "redis.pid"

function Test-Port([int]$p) {
    try {
        $c = New-Object System.Net.Sockets.TcpClient
        $iar = $c.BeginConnect("127.0.0.1", $p, $null, $null)
        $ok = $iar.AsyncWaitHandle.WaitOne(500) -and $c.Connected
        $c.Close()
        return $ok
    } catch { return $false }
}

if ($Stop) {
    if (Test-Path $pidFile) {
        $procId = [int](Get-Content $pidFile)
        Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
        Remove-Item $pidFile -Force
        Write-Host "Redis (PID $procId) 已停止" -ForegroundColor Yellow
    } else {
        Write-Host "未找到 $pidFile，无需停止" -ForegroundColor Yellow
    }
    return
}

if (-not (Test-Path $server)) { throw "找不到 redis-server.exe：$server（请用 -RedisHome 指定目录）" }

if (Test-Port $Port) {
    Write-Host "端口 $Port 已有服务在监听，跳过启动（视为 Redis 已就绪）" -ForegroundColor Yellow
} else {
    New-Item -ItemType Directory -Force -Path $runDir | Out-Null
    # 演示/压测用：关闭 RDB/AOF 持久化，仅监听回环地址，不对外暴露
    $proc = Start-Process -FilePath $server `
        -ArgumentList @("--port", "$Port", "--bind", "127.0.0.1", "--save", '""', "--appendonly", "no") `
        -WorkingDirectory $RedisHome -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput (Join-Path $runDir "redis.out.log") `
        -RedirectStandardError  (Join-Path $runDir "redis.err.log")
    Set-Content -Path $pidFile -Value $proc.Id
    Write-Host "已启动 Redis，PID=$($proc.Id)，端口 $Port" -ForegroundColor Green
}

for ($i = 0; $i -lt 20; $i++) {
    if (Test-Path $cli) {
        $pong = & $cli -p $Port ping 2>$null
        if ($pong -eq "PONG") { break }
    } elseif (Test-Port $Port) { $pong = "PONG"; break }
    Start-Sleep -Milliseconds 500
}
if ($pong -ne "PONG") { throw "Redis 启动后 10 秒内未响应 PING，请查看 logs\redis.err.log" }

if (Test-Path $cli) {
    $ver = (& $cli -p $Port info server | Select-String "redis_version").ToString().Trim()
    Write-Host "PING -> PONG  ($ver)" -ForegroundColor Green
}
