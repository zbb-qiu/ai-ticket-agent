#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
阶段 3 压测数据准备脚本（需要本地 Docker 容器 ticket-mysql / ticket-redis 正在运行）。

用法（在 jmeter 目录下执行）：
  python prepare_data.py --mode hot --users 1000          # 场景 A：1000 个独立账号抢同一张单
  python prepare_data.py --mode throughput --users 1000   # 场景 B：1000 个账号各抢一张不同的单
输出：
  data/grab-hot.csv / data/grab-throughput.csv（列：token,userId,ticketId，UTF-8 无 BOM）

说明：
- 接口幂等键是 userId + ticketId，同一账号并发请求会被幂等键直接拦截，测不到分布式锁，
  所以必须为每个线程准备独立账号；JWT 用与后端一致的 HS256 密钥离线签发，避免压测时把时间花在登录上。
- 会清空 ticket / ticket_operation_log / ticket_attachment 与 Redis（仅用于压测环境，请勿对生产执行）。
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(ROOT, "data")
DEFAULT_JWT_SECRET = "dev-only-secret-change-me-please-32bytes-min-0123456789"


def b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def sign_jwt(user_id: int, username: str, role: int, secret: str) -> str:
    now = int(time.time())
    header = {"alg": "HS256", "typ": "JWT"}
    payload = {"sub": str(user_id), "username": username, "role": role, "iat": now, "exp": now + 86400}
    head = b64url(json.dumps(header, separators=(",", ":")).encode("utf-8"))
    body = b64url(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
    signing_input = head + "." + body
    signature = hmac.new(secret.encode("utf-8"), signing_input.encode("ascii"), hashlib.sha256).digest()
    return signing_input + "." + b64url(signature)


def mysql(sql: str) -> str:
    p = subprocess.run(
        ["docker", "exec", "ticket-mysql", "mysql", "--default-character-set=utf8mb4",
         "-uroot", "-pticket123", "-N", "-e", "use ticket_agent; " + sql],
        capture_output=True)
    if p.returncode != 0:
        sys.stderr.write(p.stderr.decode("utf-8", "replace"))
    return p.stdout.decode("utf-8", "replace").strip()


def redis_pipe(commands) -> None:
    if not commands:
        return
    subprocess.run(["docker", "exec", "-i", "ticket-redis", "redis-cli"],
                   input=("\n".join(commands) + "\n").encode("utf-8"), capture_output=True, check=True)


def reset_state() -> None:
    mysql("TRUNCATE TABLE ticket_operation_log; TRUNCATE TABLE ticket_attachment; TRUNCATE TABLE ticket;")
    subprocess.run(["docker", "exec", "ticket-redis", "redis-cli", "FLUSHDB"], capture_output=True, check=True)


def ensure_users(n: int):
    """批量创建压测账号（复用 engineer 的 BCrypt 哈希，密码统一 engineer123），返回 [(id, username)]"""
    stmts = [
        f"INSERT IGNORE INTO `user` (username, password, role) "
        f"SELECT 'jm_{i:04d}', password, 1 FROM `user` WHERE username='engineer'"
        for i in range(1, n + 1)
    ]
    sql = "USE ticket_agent;\n" + ";\n".join(stmts) + ";\n"
    p = subprocess.run(["docker", "exec", "-i", "ticket-mysql", "mysql", "--default-character-set=utf8mb4",
                        "-uroot", "-pticket123"], input=sql.encode("utf-8"), capture_output=True)
    if p.returncode != 0:
        sys.stderr.write(p.stderr.decode("utf-8", "replace"))
        sys.exit(1)
    rows = mysql("SELECT id, username FROM `user` WHERE username LIKE 'jm_%' ORDER BY username")
    users = []
    for line in rows.splitlines():
        parts = line.split("\t")
        if len(parts) == 2:
            users.append((int(parts[0]), parts[1]))
    if len(users) < n:
        sys.exit(f"账号数量不足: 需要 {n}，实际 {len(users)}")
    return users[:n]


def write_csv(filename: str, rows) -> str:
    os.makedirs(DATA_DIR, exist_ok=True)
    path = os.path.join(DATA_DIR, filename)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("token,userId,ticketId\n")
        for token, uid, tid in rows:
            f.write(f"{token},{uid},{tid}\n")
    return path


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["hot", "throughput"], required=True)
    parser.add_argument("--users", type=int, default=1000)
    parser.add_argument("--secret", default=os.environ.get("JWT_SECRET", DEFAULT_JWT_SECRET))
    args = parser.parse_args()

    n = args.users
    reset_state()
    users = ensure_users(n)
    tokens = [(sign_jwt(uid, name, 1, args.secret), uid) for uid, name in users]

    if args.mode == "hot":
        mysql("INSERT INTO ticket (title, description, priority, status, creator_id) "
              "VALUES ('JMeter热点单-并发抢同一张', '场景A 防超卖压测', 3, 0, 2)")
        tid = int(mysql("SELECT MAX(id) FROM ticket"))
        redis_pipe([f"HSET ticket:status:{tid} status 0"])
        path = write_csv("grab-hot.csv", [(tok, uid, tid) for tok, uid in tokens])
        print(f"[hot] 热点工单 id={tid}, 账号 {n} 个 -> {path}")
    else:
        batch = 500
        for start in range(0, n, batch):
            values = ",".join(
                f"('JMeter吞吐单-{i:04d}', '场景B 多单吞吐压测', 1, 0, 2)" for i in range(start + 1, min(start + batch, n) + 1)
            )
            mysql("INSERT INTO ticket (title, description, priority, status, creator_id) VALUES " + values)
        ticket_ids = [int(x) for x in mysql("SELECT id FROM ticket ORDER BY id").splitlines() if x.strip()]
        if len(ticket_ids) < n:
            sys.exit(f"工单数量不足: 需要 {n}，实际 {len(ticket_ids)}")
        ticket_ids = ticket_ids[:n]
        redis_pipe([f"HSET ticket:status:{tid} status 0" for tid in ticket_ids])
        path = write_csv("grab-throughput.csv",
                         [(tokens[i][0], tokens[i][1], ticket_ids[i]) for i in range(n)])
        print(f"[throughput] 待处理工单 {n} 张 (id {ticket_ids[0]}~{ticket_ids[-1]}), 账号 {n} 个 -> {path}")


if __name__ == "__main__":
    main()
