#!/usr/bin/env python3
"""
羽毛球场馆预约平台并发压测与一致性对账脚本（纯 Python 标准库，零额外依赖）。
默认执行 1000 次抢场并发请求（包含重复用户攻击），输出：
- 成功数 / 库存不足数 / 重复拦截数 / 错误数
- 吞吐 QPS、P50 / P95 / P99 延迟
- 等待 Stream 消费完成后自动调用 /api/admin/reconcile 校验 0 超卖、0 重复预约、库存对账一致。
"""
import argparse
import concurrent.futures
import json
import statistics
import time
import urllib.error
import urllib.request


def request_json(method, url, body=None, timeout=10, token=None):
    data = None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    if body is not None:
        data = json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            elapsed_ms = (time.perf_counter() - start) * 1000.0
            payload = json.loads(resp.read().decode("utf-8"))
            return resp.status, payload, elapsed_ms
    except urllib.error.HTTPError as e:
        elapsed_ms = (time.perf_counter() - start) * 1000.0
        try:
            payload = json.loads(e.read().decode("utf-8"))
        except Exception:
            payload = {"message": str(e)}
        return e.code, payload, elapsed_ms
    except Exception as e:
        elapsed_ms = (time.perf_counter() - start) * 1000.0
        return 0, {"message": str(e)}, elapsed_ms


def percentile(values, pct):
    if not values:
        return 0.0
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(round((pct / 100.0) * (len(s) - 1)))))
    return s[idx]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://127.0.0.1:8080")
    parser.add_argument("--slot-ids", default="1,2", help="逗号分隔，1或2个连续时段ID")
    parser.add_argument("--capacity", type=int, default=100)
    parser.add_argument("--requests", type=int, default=1000)
    parser.add_argument("--concurrency", type=int, default=50)
    parser.add_argument("--dup-ratio", type=float, default=0.1, help="重复用户请求占比（验证防重）")
    args = parser.parse_args()

    slot_ids = [int(x.strip()) for x in args.slot_ids.split(",")]

    print(f"[1/4] 重置时段 {slot_ids} 库存为 {args.capacity} ...")
    for sid in slot_ids:
        code, resp, _ = request_json("POST", f"{args.base}/api/admin/slots/{sid}/reset?capacity={args.capacity}")
        assert code == 200, f"Reset slot {sid} failed: {code} {resp}"

    # 构造请求列表：包含一部分重复 userId，验证 Lua + DB 唯一索引双层防重
    tasks = []
    unique_count = max(1, int(args.requests * (1.0 - args.dup_ratio)))
    for i in range(args.requests):
        uid = 10000 + (i % unique_count)
        tasks.append({"userId": uid, "slotIds": slot_ids})

    # 登录不计入压测耗时：每个唯一用户先换取 token（演示级登录）
    print(f"[1.5/4] 为 {unique_count} 个用户登录签发 token（不计入压测耗时）...")
    tokens = {}
    for uid in sorted({t["userId"] for t in tasks}):
        code, resp, _ = request_json("POST", f"{args.base}/api/auth/login", {"userId": uid})
        assert code == 200, f"Login {uid} failed: {code} {resp}"
        tokens[uid] = resp["data"]["token"]

    print(f"[2/4] 发起 {args.requests} 次抢场（并发 {args.concurrency}，时段 {slot_ids}，重复占比 {args.dup_ratio:.0%}）...")
    t0 = time.perf_counter()
    latencies = []
    stats = {"ok": 0, "sold_out": 0, "dup": 0, "error": 0}

    def worker(payload):
        code, resp, ms = request_json("POST", f"{args.base}/api/bookings", payload, token=tokens[payload["userId"]])
        return code, resp, ms

    with concurrent.futures.ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        for code, resp, ms in pool.map(worker, tasks):
            latencies.append(ms)
            if code in (200, 202):
                stats["ok"] += 1
            elif code == 409:
                msg = str(resp.get("message", ""))
                if "重复" in msg:
                    stats["dup"] += 1
                else:
                    stats["sold_out"] += 1
            else:
                stats["error"] += 1

    total_sec = time.perf_counter() - t0
    qps = args.requests / total_sec if total_sec > 0 else 0

    print("\n=== 压测结果 ===")
    print(f"总耗时     : {total_sec:.2f} s")
    print(f"吞吐量 QPS : {qps:.1f}")
    print(f"P50 / P95 / P99 : {percentile(latencies,50):.1f}ms / {percentile(latencies,95):.1f}ms / {percentile(latencies,99):.1f}ms (avg {statistics.mean(latencies):.1f}ms)")
    print(f"成功受理   : {stats['ok']}  (理论上限 {args.capacity})")
    print(f"库存不足   : {stats['sold_out']}")
    print(f"重复拦截   : {stats['dup']}")
    print(f"异常/超时  : {stats['error']}")

    print("\n[3/4] 等待 Redis Stream 异步落库消费完成...")
    for _ in range(30):
        _, pend, _ = request_json("GET", f"{args.base}/api/admin/stream/pending")
        pending_count = pend.get("data", {}).get("pendingCount", 0)
        if pending_count == 0:
            break
        time.sleep(0.5)
    time.sleep(1.5)

    print("[4/4] 执行库存与订单对账...")
    _, report, _ = request_json("GET", f"{args.base}/api/admin/reconcile")
    data = report.get("data", {})
    print(f"对账通过   : {data.get('allBalanced')}")
    print(f"超卖数量   : {data.get('totalOversell')}")
    print(f"重复预约对 : {data.get('totalDuplicates')}")
    for item in data.get("items", []):
        if item["slotId"] in slot_ids:
            print(f"  slot={item['slotId']} total={item['totalStock']} dbLeft={item['dbRemainingStock']} redisLeft={item['redisRemainingStock']} activeOrders={item['activeOrderItems']} dup={item['duplicatePairs']} balanced={item['balanced']}")

    assert stats["ok"] <= args.capacity, "超卖！成功受理数超过库存上限"
    assert data.get("totalOversell", -1) == 0, "对账发现超卖！"
    assert data.get("totalDuplicates", -1) == 0, "对账发现重复预约！"
    assert data.get("allBalanced") is True, "对账不一致！"
    print("\n✅ 压测与对账校验全部通过：0 超卖、0 重复预约、库存与订单一致。")


if __name__ == "__main__":
    main()
