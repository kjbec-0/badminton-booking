# 基于 Spring Boot 与 Redis 的羽毛球场馆预约平台

高并发羽毛球场馆预约后端平台，聚焦 **原子抢场、连续时段防脏单、消息可靠性与防重复预约、缓存组件封装、GEO 距离检索与 ZSet 滚动分页**。

## 技术栈

- **Java 21 LTS** / **Spring Boot 3.4** / **MyBatis-Plus 3.5**
- **MySQL 8.0**（InnoDB 事务 + 唯一索引兜底 + 库存/订单对账）
- **Redis 7.2**（Lua 原子脚本 / Stream 消费者组 / GEO / ZSet）
- **SpringDoc OpenAPI (Swagger UI)** / **Docker & Docker Compose**

## 架构与核心链路

```mermaid
flowchart LR
    Client[客户端 / 压测脚本] -->|POST /api/bookings| App[Spring Boot]
    App -->|1次 Lua 往返<br/>查重+全时段库存校验+扣减+XADD| Redis[(Redis)]
    Redis -->|XREADGROUP / XPENDING / XACK| Consumer[StreamOrderConsumer]
    Consumer -->|分布式锁包裹 TransactionTemplate| MySQL[(MySQL 8.0)]
    App -->|GEO / ZSet / CacheClient| Redis
```

### 简历亮点对应实现

| 模块 | 文件位置 | 关键设计 |
| --- | --- | --- |
| 单 Lua 原子抢场 | `src/main/resources/lua/booking_grab.lua` | 将重复预约校验、库存校验、场地扣减、`XADD` 投递合并进 1 次 Redis 往返 |
| 连续 2 小时防脏单 | `BookingService` + `booking_grab.lua` | 两阶段脚本：先全量只读校验所有时段，任一时段无场整体失败，避免“只订到一半” |
| 至少一次投递 & 重放 | `StreamOrderConsumer` | 基于 `XREADGROUP + XPENDING + XACK` 实现消费确认与失败/超时重放（DB 提交后再 `XACK`） |
| 锁释放早于事务提交修复 | `OrderPersistenceService` | 用分布式锁包裹编程式事务 `TransactionTemplate`，`finally` 中 Lua 安全解锁，叠加 `(user_id, slot_id)` 唯一索引兜底 |
| 库存与订单对账 | `ReconcileService` (`/api/admin/reconcile`) | 校验 `total_stock = db_stock + active_orders = redis_stock + active_orders` 且 `duplicate_pairs = 0` |
| 通用缓存组件 | `cache/CacheClient.java` | 空值占位防穿透 + 互斥锁双重检查重建防击穿（Lua 校验 token 安全释放） |
| 附近场馆排序 | `VenueService` (`/api/venues/nearby`) | Redis `GEOADD` / `GEOSEARCH` 按距离升序返回 |
| 约球动态滚动分页 | `FeedService` (`/api/feeds/scroll`) | 推模式写入粉丝 `ZSet` 收件箱，`ZREVRANGEBYSCORE` 游标分页并处理同毫秒 `offset` |

## 快速启动

### 方式一：Docker Compose（推荐）

```powershell
# 1. 只启动 MySQL(3307) 与 Redis(6379)，自动执行 sql/init.sql
docker compose up -d

# 2. 复制环境变量模板（如需改密码）
Copy-Item .env.example .env

# 3. 编译启动应用
mvn spring-boot:run
```

或者一键拉起全部容器（含应用）：

```powershell
docker compose --profile full up -d --build
```

### 方式二：复用本地 MySQL 8.0 Workbench + Docker Redis

1. 在 MySQL Workbench 中执行 `sql/init.sql`
2. 仅启动 Redis：`docker compose up -d redis`
3. 通过环境变量指定你的本地 MySQL（默认端口 `3306`）并启动：

```powershell
$env:MYSQL_PORT="3306"
$env:MYSQL_PASSWORD="你的本地MySQL密码"
mvn spring-boot:run
```

启动后访问 Swagger UI：<http://localhost:8080/swagger-ui.html>

## 常用 API 与压测

```powershell
# 预热时段库存与 GEO 索引
Invoke-RestMethod -Method Post http://localhost:8080/api/admin/slots/preload
Invoke-RestMethod -Method Post http://localhost:8080/api/admin/venues/geo-sync

# 运行 1000 次抢场并发压测（连续 2 小时时段 1,2 + 10% 重复用户）并自动对账
python scripts/stress_test.py --slot-ids 1,2 --capacity 100 --requests 1000 --concurrency 50
```

> 建议把真实压测环境（CPU/内存/并发数）与实测 P99 / QPS 写进简历和报告。

## 关联 GitHub 与 Gitee 双远端

```powershell
git init
git add .
git commit -m "feat: initial badminton booking platform"
git branch -M main

# 添加 GitHub 与 Gitee 远端（替换为你的真实仓库地址）
git remote add origin https://github.com/<你的用户名>/badminton-booking.git
git remote add gitee  https://gitee.com/<你的用户名>/badminton-booking.git

git push -u origin main
git push -u gitee main
```
