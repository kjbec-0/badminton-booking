<#
.SYNOPSIS
  编译并启动 Spring Boot 应用，连接本地 MySQL 8.0(3306) + 本地 Redis(6379)。

.EXAMPLE
  .\scripts\run_app.ps1               # 前台运行（Ctrl+C 停止）
  .\scripts\run_app.ps1 -Background   # 后台运行，日志在 logs\app.out.log
  .\scripts\run_app.ps1 -Stop         # 停止后台应用
#>
param(
    [switch]$Background,
    [switch]$Stop,
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$logs = Join-Path $root "logs"
$pidFile = Join-Path $logs "app.pid"

if ($Stop) {
    if (Test-Path $pidFile) {
        Stop-Process -Id ([int](Get-Content $pidFile)) -Force -ErrorAction SilentlyContinue
        Remove-Item $pidFile -Force
        Write-Host "应用已停止" -ForegroundColor Yellow
    }
    return
}

. (Join-Path $PSScriptRoot "_common.ps1")
Ensure-MySqlEnv $root

$env:JAVA_HOME = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { "D:\Java\jdk" }
$mvnBin = "C:\Java_Resume_Projects\_tools\apache-maven-3.9.16\bin"
$env:PATH = "$mvnBin;$($env:JAVA_HOME)\bin;$($env:PATH)"

Push-Location $root
try {
    if (-not $SkipBuild) {
        Write-Host "[1/2] mvn -DskipTests package ..." -ForegroundColor Cyan
        mvn -q -B -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "Maven 构建失败" }
    }
    $jar = Join-Path $root "target\badminton-booking-1.0.0.jar"
    Write-Host "[2/2] 启动应用 -> http://localhost:8080/  (MySQL $($env:MYSQL_HOST):$($env:MYSQL_PORT)/$($env:MYSQL_DB))" -ForegroundColor Cyan
    if ($Background) {
        New-Item -ItemType Directory -Force -Path $logs | Out-Null
        $p = Start-Process -FilePath (Join-Path $env:JAVA_HOME "bin\java.exe") -ArgumentList @("-jar", "`"$jar`"") `
            -WorkingDirectory $root -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput (Join-Path $logs "app.out.log") -RedirectStandardError (Join-Path $logs "app.err.log")
        Set-Content $pidFile $p.Id
        for ($i = 0; $i -lt 60; $i++) {
            try { $h = Invoke-RestMethod "http://127.0.0.1:8080/actuator/health" -TimeoutSec 2; if ($h.status -eq "UP") { break } } catch { }
            if ($p.HasExited) { throw "应用启动失败，请查看 logs\app.out.log" }
            Start-Sleep -Seconds 1
        }
        Write-Host "应用已就绪，PID=$($p.Id)" -ForegroundColor Green
    } else {
        & (Join-Path $env:JAVA_HOME "bin\java.exe") -jar $jar
    }
} finally {
    Pop-Location
}
