param(
    [string]$BaseUrl = "http://127.0.0.1:8080"
)

$ErrorActionPreference = "Stop"

Write-Host "`n[1] 预热时段库存与场馆 GEO ..." -ForegroundColor Cyan
Invoke-RestMethod -Method Post "$BaseUrl/api/admin/slots/preload" | ConvertTo-Json -Depth 4
Invoke-RestMethod -Method Post "$BaseUrl/api/admin/venues/geo-sync" | ConvertTo-Json -Depth 4

Write-Host "`n[2] GEO 附近场馆检索（南京新街口附近，按距离升序）..." -ForegroundColor Cyan
Invoke-RestMethod "$BaseUrl/api/venues/nearby?lng=118.784&lat=32.041&radiusKm=30&limit=5" | ConvertTo-Json -Depth 5

Write-Host "`n[3] CacheClient 场馆详情查询（命中互斥锁/空值防穿透）..." -ForegroundColor Cyan
Invoke-RestMethod "$BaseUrl/api/venues/1" | ConvertTo-Json -Depth 4
try {
    Invoke-RestMethod "$BaseUrl/api/venues/999999" | Out-Null
} catch {
    Write-Host "不存在场馆已返回 404 并写入空值占位防穿透。" -ForegroundColor Green
}

Write-Host "`n[4] 演示登录 + 抢场连续 2 小时（slotIds=[1,2]）..." -ForegroundColor Cyan
$login = Invoke-RestMethod -Method Post "$BaseUrl/api/auth/login" -ContentType "application/json" -Body (@{ userId = 20001 } | ConvertTo-Json)
$h20001 = @{ Authorization = "Bearer $($login.data.token)" }
$body = @{ userId = 20001; slotIds = @(1, 2) } | ConvertTo-Json
$grab = Invoke-RestMethod -Method Post "$BaseUrl/api/bookings" -ContentType "application/json" -Body $body -Headers $h20001
$grab | ConvertTo-Json -Depth 4

Write-Host "`n[5] 发布约球动态 + ZSet 滚动分页查询..." -ForegroundColor Cyan
$feedBody = @{ userId = 1001; venueId = 1; title = "明晚19点双打测试局"; content = "欢迎中羽3.0+球友" } | ConvertTo-Json
$login1001 = Invoke-RestMethod -Method Post "$BaseUrl/api/auth/login" -ContentType "application/json" -Body (@{ userId = 1001 } | ConvertTo-Json)
Invoke-RestMethod -Method Post "$BaseUrl/api/feeds" -ContentType "application/json" -Body $feedBody -Headers @{ Authorization = "Bearer $($login1001.data.token)" } | Out-Null
Invoke-RestMethod "$BaseUrl/api/feeds/scroll?userId=1002&count=5" | ConvertTo-Json -Depth 5

Start-Sleep -Seconds 2
Write-Host "`n[6] 查看 Stream Pending 与库存/订单对账..." -ForegroundColor Cyan
Invoke-RestMethod "$BaseUrl/api/admin/stream/pending" | ConvertTo-Json -Depth 4
Invoke-RestMethod "$BaseUrl/api/admin/reconcile" | ConvertTo-Json -Depth 5
