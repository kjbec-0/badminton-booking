# 公共函数：加载 .env（若存在）并安全获取 MySQL 密码。被 init_db.ps1 / run_app.ps1 dot-source 使用。
# 密码只存在于当前进程环境变量中，不会写入命令行参数、日志或 Git。

function Import-DotEnv([string]$Path) {
    if (-not (Test-Path $Path)) { return }
    foreach ($line in Get-Content $Path -Encoding UTF8) {
        $t = $line.Trim()
        if ($t -eq "" -or $t.StartsWith("#")) { continue }
        $idx = $t.IndexOf("=")
        if ($idx -lt 1) { continue }
        $k = $t.Substring(0, $idx).Trim()
        $v = $t.Substring($idx + 1).Trim().Trim('"').Trim("'")
        if (-not [Environment]::GetEnvironmentVariable($k, "Process")) {
            [Environment]::SetEnvironmentVariable($k, $v, "Process")
        }
    }
}

function Ensure-MySqlEnv([string]$ProjectRoot) {
    Import-DotEnv (Join-Path $ProjectRoot ".env")
    if (-not $env:MYSQL_HOST) { $env:MYSQL_HOST = "127.0.0.1" }
    # 本机 MySQL 8.0 服务监听 3306（.env.example 里的 3307 仅对应 docker-compose）
    if (-not $env:MYSQL_PORT -or $env:MYSQL_PORT -eq "3307") { $env:MYSQL_PORT = "3306" }
    if (-not $env:MYSQL_USER) { $env:MYSQL_USER = "root" }
    if (-not $env:MYSQL_DB)   { $env:MYSQL_DB = "badminton_booking" }
    if (-not $env:MYSQL_PASSWORD -or $env:MYSQL_PASSWORD -eq "your_mysql_password_here") {
        $sec = Read-Host "请输入本地 MySQL 用户 [$($env:MYSQL_USER)] 的密码（输入不回显）" -AsSecureString
        $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
        try { $env:MYSQL_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    }
}
