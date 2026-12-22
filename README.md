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
| 原子取消预约 | `BookingService.cancel` + `booking_cancel.lua` (`DELETE /api/bookings/{orderId}`) | 用户级分布式锁包裹 `TransactionTemplate`（订单条件 UPDATE + 明细置取消 + DB 库存归还），提交后执行 Lua（`SREM` 成功才 `INCR`）再解锁；DB 先于 Redis，失败只会少卖不会超卖；已开始（开始时间 ≤ 当前时间）的时段不可取消，返回 `409` |
| 取消后可重订 | `sql/init.sql` | 唯一索引 `(user_id, slot_id, active_flag)`，`active_flag` 为生成列（有效=1，取消=NULL），同一用户同一时段同时仅 1 条有效明细，且保留取消历史 |
| 库存与订单对账 | `ReconcileService` (`/api/admin/reconcile`) | 校验 `total_stock = db_stock + active_orders = redis_stock + active_orders` 且 `duplicate_pairs = 0` |
| 通用缓存组件 | `cache/CacheClient.java` | 空值占位防穿透 + 互斥锁双重检查重建防击穿（Lua 校验 token 安全释放） |
| 附近场馆排序 | `VenueService` (`/api/venues/nearby`) | Redis `GEOADD` / `GEOSEARCH` 按距离升序返回 |
| 约球动态滚动分页 | `FeedService` (`/api/feeds/scroll`) | 推模式写入粉丝 `ZSet` 收件箱，`ZREVRANGEBYSCORE` 游标分页并处理同毫秒 `offset` |

## 快速启动

### 方式零：纯本地（无需 Docker / WSL2，本项目实测环境）

前置：本机 MySQL 8.0（3306）、Java 21+、Maven、便携版 Redis 7.2.7。把 `.env.example` 复制为 `.env`（已被 `.gitignore` 忽略）并填入真实密码，或运行脚本时按提示输入（不回显）。

```powershell
.\scripts\start_local_redis.ps1     # 启动本地 Redis 并 PING 校验
.\scripts\init_db.ps1               # 在本地 MySQL 执行 sql/init.sql（旧表结构会自动迁移）
.\scripts\run_app.ps1               # 编译并启动应用（前台，窗口保持打开）
```

> 若在 **cmd.exe** 中执行，需写成 `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\init_db.ps1`，直接输入 `.ps1` 只会用编辑器打开文件。

启动后访问演示控制台 <http://localhost:8080/>（零构建静态页：GEO 附近场馆、场馆详情与防穿透测试、1h/连续 2h 抢场与取消、约球动态 ZSet 滚动分页、一键对账与 Stream Pending 监控）。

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

## 实测结果（真实运行数据）

**测试环境**：Windows 11 单机；AMD Ryzen 9 8945H / 15.3 GB 内存；Java 24（`--release 21`）、Spring Boot 3.4.5；本机 MySQL 8.0（3306）、Redis 7.2.7（Windows 便携版，单实例）；压测客户端 `scripts/stress_test.py`（Python 标准库，50 并发线程）与应用、Redis、MySQL **同机运行**。

**场景**：连续 2 小时（时段 1、2）抢场，每个时段库存 100，1000 次请求、50 并发，其中约 10% 为重复用户（验证防重）。三次独立运行（每次均先重置库存）：

| 运行 | QPS | P50 | P95 | P99 | 成功受理 | 库存不足 | 重复拦截 | 异常/超时 | 对账 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| #1 | 1543.4 | 23.4 ms | 41.4 ms | 52.2 ms | 100 | 803 | 97 | 0 | 通过 |
| #2 | 1779.3 | 21.1 ms | 35.8 ms | 42.7 ms | 100 | 803 | 97 | 0 | 通过 |
| #3 | 1829.1 | 20.5 ms | 35.2 ms | 45.3 ms | 100 | 803 | 97 | 0 | 通过 |

- **0 超卖**：成功受理恒等于库存上限 100；落库完成后两个时段均为 `DB 剩余 = Redis 剩余 = 0`、有效订单明细 100，对账 `totalOversell = 0`、`totalDuplicates = 0`、`allBalanced = true`。
- **取消预约专项**：对同一订单 20 个并发 `DELETE`，结果为 1 次 `200` + 19 次 `409`，取消后 DB 与 Redis 库存均回到总库存，对账通过；越权取消返回 `403`，取消后可重新预约同一时段。
- **单元测试**：`mvn test` 共 40 个用例全部通过（含落库锁包事务顺序与幂等、Feed 同毫秒 offset、对账检测、取消预约流程、已开始时段不可取消、登录态与越权校验）。

> 说明：以上为单机、同机压测、仅 1000 次请求的小规模结果，吞吐与延迟受客户端同机争用影响，仅作该环境下的参考，不代表生产容量。

## 运行截图说明

仓库未内置截图文件，按下列清单在本地运行后自行截图并放入 `docs/screenshots/`（可再在此处引用）：

| 建议文件名 | 截取位置 | 要点 |
| --- | --- | --- |
| `01-geo-nearby.png` | <http://localhost:8080/> 模块 1 | 按距离升序的附近场馆列表 |
| `02-cache-penetration.png` | 模块 2「穿透测试」 | 第 1 次回源、第 2/3 次命中空值占位的耗时对比 |
| `03-grab-and-cancel.png` | 模块 3、4 | 连续 2 小时抢场、订单列表、取消后状态变为「已取消」 |
| `04-feed-scroll.png` | 模块 5 | 「连发 5 条」后分页加载更多，无重复无遗漏 |
| `05-reconcile.png` | 模块 6 | 一键对账：超卖 0、重复预约 0、总体通过 |
| `06-stress-test.png` | 终端 | `scripts/stress_test.py` 的结果输出 |

> 建议把真实压测环境（CPU/内存/并发数）与实测 P99 / QPS 写进简历和报告，并以你本机重跑的结果为准。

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

## 演示级登录态与测试分层

- **登录态**：POST /api/auth/login {userId} 签发随机 token 存入 Redis（`auth:token:<token>`，TTL 120 分钟），POST /api/auth/logout 使其失效。项目没有用户表与密码体系，因此这是**演示级**登录，只用于保证「请求身份 = 操作对象」，不是真正的身份认证。
- **受保护接口**：`/api/bookings/**` 与 `POST /api/feeds` 需 `Authorization: Bearer <token>`；缺失或失效返回 `401`；请求体/路径中的 `userId` 与登录用户不一致返回 `403`；取消预约可省略 `userId` 参数。场馆查询、动态滚动查询与 `/api/admin/**` 仍开放（演示环境）。可用 `BOOKING_AUTH_ENABLED=false` 关闭。
- **测试分层**：`mvn test` 含纯单元测试与 `AuthWebTest`（Spring MVC 上下文 + 真实拦截器/控制器/异常处理，服务层 Mock，不依赖外部服务）；`AuthFlowIT` 为全上下文集成测试（真实 MySQL + Redis），默认不运行，用 `scripts\run_it.ps1` 执行。因本机未启用 Docker，暂未使用 Testcontainers。