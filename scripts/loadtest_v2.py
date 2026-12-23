#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
v2.0 复测脚本（真实环境：MySQL/Redis/RocketMQ/后端 8080 均已启动）。

用法：
  python scripts/loadtest_v2.py --users 200

场景：
  1) 热点抢单：N 个工程师并发抢同一张待处理工单，验证 v2 权限/分组改造后仍无超卖、无重复落库
  2) 并发查询：管理员 300 并发查询工单列表，验证列表接口（含数据权限过滤）吞吐
说明：
  - 压测账号复用 jmeter/prepare_data.py 创建的 jm_0001~jm_1000（密码 engineer123，角色工程师）；
  - 抢单走完整 HTTP 链路（JWT 携带 perms/deptId 的 v2 token 由登录接口签发）；
  - 抢单为 Redis 预占 + RocketMQ 异步落库，结果以轮询工单详情最终状态为准。
"""
import argparse
import json
import statistics
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8080/api"


def http_json(method: str, path: str, token: str = None, body: dict = None, timeout: float = 15.0):
    """返回 (http_status, business_code, data, latency_ms)"""
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", "replace")
            cost = (time.perf_counter() - start) * 1000
            parsed = json.loads(raw)
            return resp.status, parsed.get("code"), parsed.get("data"), cost
    except urllib.error.HTTPError as e:
        cost = (time.perf_counter() - start) * 1000
        raw = e.read().decode("utf-8", "replace")
        try:
            parsed = json.loads(raw)
            return e.code, parsed.get("code"), parsed.get("data"), cost
        except Exception:
            return e.code, -1, raw, cost


def login(username: str, password: str):
    status, code, data, _ = http_json("POST", "/auth/login", body={"username": username, "password": password})
    if status != 200 or code != 0:
        raise RuntimeError(f"登录失败 {username}: status={status} code={code} data={data}")
    return data["token"], data["user"]


def percentile(values, p):
    if not values:
        return 0.0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, int(round((p / 100) * len(ordered) + 0.5)) - 1))
    return ordered[idx]


def mysql(sql: str) -> str:
    import subprocess

    p = subprocess.run(
        ["docker", "exec", "ticket-mysql", "mysql", "-uroot", "-pticket123", "-N", "-e", "use ticket_agent; " + sql],
        capture_output=True,
    )
    if p.returncode != 0:
        raise RuntimeError(p.stderr.decode("utf-8", "replace"))
    return p.stdout.decode("utf-8", "replace").strip()


def run_hot_grab(users: int):
    print(f"\n===== 场景 1：{users} 并发抢同一张热点工单 =====")
    # 1. 准备账号并并发登录拿 v2 token
    names = [f"jm_{i:04d}" for i in range(1, users + 1)]
    t0 = time.perf_counter()
    tokens = []
    with ThreadPoolExecutor(max_workers=32) as pool:
        for token, user in pool.map(lambda n: login(n, "engineer123"), names):
            tokens.append((token, user))
    print(f"登录 {len(tokens)} 个账号耗时 {time.perf_counter() - t0:.2f}s；示例权限数={len(tokens[0][1]['perms'])}")
    assert "ticket:grab" in tokens[0][1]["perms"], "v2 token 缺少 ticket:grab 权限"

    # 2. 通过正常建单接口创建待处理工单（直接 SQL 插入会绕过布隆过滤器导致详情查询被判不存在）
    emp_token, _ = login("employee", "employee123")
    status, code, created, _ = http_json(
        "POST",
        "/tickets",
        token=emp_token,
        body={
            "title": f"v2复测热点单-{int(time.time())}",
            "description": "v2 复测：并发抢同一张工单",
            "priority": 3,
        },
    )
    if status != 200 or code != 0:
        raise RuntimeError(f"创建热点工单失败: status={status} code={code} data={created}")
    ticket_id = int(created["id"])
    # AI 异步分类可能自动归组，这里置空分组让所有工程师账号都可参与抢单（仅压测环境）
    mysql(f"UPDATE ticket SET group_id=NULL WHERE id={ticket_id}")
    print(f"热点工单 id={ticket_id}")

    # 3. 所有线程在栅栏处对齐后同时发起抢单
    barrier = threading.Barrier(users)
    results = []
    lock = threading.Lock()

    def grab(item):
        token, _user = item
        try:
            barrier.wait(timeout=30)
        except threading.BrokenBarrierError:
            pass
        status, code, data, cost = http_json("POST", f"/tickets/{ticket_id}/grab", token=token)
        with lock:
            results.append((status, code, cost, data))

    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=users) as pool:
        list(pool.map(grab, tokens))
    elapsed = time.perf_counter() - start

    latencies = [r[2] for r in results]
    codes = {}
    for r in results:
        key = f"http{r[0]}/code{r[1]}"
        codes[key] = codes.get(key, 0) + 1
    success = sum(1 for r in results if r[1] == 0)
    print(f"总请求 {len(results)}，耗时 {elapsed:.2f}s，吞吐 {len(results) / elapsed:.1f} req/s")
    print(
        "延迟(ms) 平均 {:.0f} / P50 {:.0f} / P90 {:.0f} / P95 {:.0f} / P99 {:.0f} / Max {:.0f}".format(
            statistics.mean(latencies),
            percentile(latencies, 50),
            percentile(latencies, 90),
            percentile(latencies, 95),
            percentile(latencies, 99),
            max(latencies),
        )
    )
    print("响应分布:", codes)

    # 4. 轮询最终一致性：等待 MQ 消费落库
    admin_token, _ = login("admin", "admin123")
    final = None
    for _ in range(40):
        _, _, detail, _ = http_json("GET", f"/tickets/{ticket_id}", token=admin_token)
        if detail and detail.get("status") == 1:
            final = detail
            break
        time.sleep(0.25)
    if not final:
        raise RuntimeError("等待抢单落库超时")
    grab_logs = [log for log in final.get("logs", []) if log.get("operation") == "GRAB"]
    db_grab_count = int(mysql(f"SELECT COUNT(*) FROM ticket_operation_log WHERE ticket_id={ticket_id} AND operation='GRAB'"))
    print(
        f"最终状态: status={final['status']} handlerId={final['handlerId']} handler={final['handlerName']} "
        f"接口日志GRAB={len(grab_logs)} DB GRAB记录={db_grab_count} firstResponseTime={final['firstResponseTime']}"
    )
    assert success == 1, f"成功抢单数应为 1，实际 {success}"
    assert db_grab_count == 1, f"DB GRAB 记录应为 1，实际 {db_grab_count}"
    assert final["handlerId"] is not None, "最终处理人为空"
    print("结论：v2 权限与分组改造后，高并发抢单仍保持 1 人成功、0 超卖、0 重复落库")


def run_query_load(concurrency: int = 300):
    print(f"\n===== 场景 2：{concurrency} 并发查询工单列表（管理员 scope=all）=====")
    admin_token, _ = login("admin", "admin123")
    barrier = threading.Barrier(concurrency)
    latencies = []
    errors = 0
    lock = threading.Lock()

    def query(_i):
        nonlocal errors
        try:
            barrier.wait(timeout=30)
        except threading.BrokenBarrierError:
            pass
        status, code, _data, cost = http_json("GET", "/tickets?scope=all&page=1&size=10", token=admin_token)
        with lock:
            latencies.append(cost)
            if status != 200 or code != 0:
                errors += 1

    start = time.perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        list(pool.map(query, range(concurrency)))
    elapsed = time.perf_counter() - start
    print(
        f"总请求 {len(latencies)}，错误 {errors}，耗时 {elapsed:.2f}s，吞吐 {len(latencies) / elapsed:.1f} req/s；"
        "延迟(ms) 平均 {:.0f} / P95 {:.0f} / P99 {:.0f} / Max {:.0f}".format(
            statistics.mean(latencies),
            percentile(latencies, 95),
            percentile(latencies, 99),
            max(latencies),
        )
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--users", type=int, default=200, help="热点抢单并发账号数（复用 jm_ 账号）")
    parser.add_argument("--query", type=int, default=300, help="列表查询并发数")
    args = parser.parse_args()
    run_hot_grab(args.users)
    run_query_load(args.query)
