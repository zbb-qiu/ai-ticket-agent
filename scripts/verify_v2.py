"""v2.0 全链路验收脚本（真实环境：后端 8080 + Agent 8000 + MySQL/Redis/RocketMQ/MinIO/Qdrant）。

运行：agent/.venv/Scripts/python.exe scripts/verify_v2.py
覆盖：四角色登录 → 提单 → 抢单池/指派 → 评论/内部备注 → 解决/验收/评价/重开 → 通知/审计
     → AI 面板（建议/相似/摘要/草稿）→ AI 会话持久化/赞踩 → 知识库管理/检索测试
     → 统计看板 → 全局搜索 → 用户/角色权限管理。
"""
import json
import sys
import time

import httpx

BASE = "http://127.0.0.1:8080"
AGENT = "http://127.0.0.1:8000"
c = httpx.Client(base_url=BASE, timeout=120)

passed, failed = [], []


def check(name, cond, detail=""):
    if cond:
        passed.append(name)
        print(f"  [PASS] {name}")
    else:
        failed.append(name)
        print(f"  [FAIL] {name} {detail}")


def login(username, password):
    r = c.post("/api/auth/login", json={"username": username, "password": password})
    body = r.json()
    assert body["code"] == 0, f"login {username} failed: {body}"
    return body["data"]["token"], body["data"]["user"]


def H(token):
    return {"Authorization": f"Bearer {token}"}


def ok(resp):
    body = resp.json()
    return body.get("code") == 0, body


print("== 1. 四角色登录 ==")
admin_t, admin_u = login("admin", "admin123")
sup_t, sup_u = login("supervisor", "supervisor123")
eng_t, eng_u = login("engineer", "engineer123")
emp_t, emp_u = login("employee", "employee123")
check("admin 角色=0 且有 user:manage", admin_u["role"] == 0 and "user:manage" in admin_u["perms"])
check("supervisor 角色=1 且有 ticket:assign", sup_u["role"] == 1 and "ticket:assign" in sup_u["perms"])
check("engineer 角色=2 且有 ticket:grab", eng_u["role"] == 2 and "ticket:grab" in eng_u["perms"])
check("employee 角色=3 且无 ticket:assign", emp_u["role"] == 3 and "ticket:assign" not in emp_u["perms"])

print("== 2. 员工提单 + SLA 计算 ==")
r = c.post("/api/tickets", headers=H(emp_t), json={
    "title": f"VPN 连接超时验收-{int(time.time())}",
    "description": "出差在酒店连接公司 VPN 报错 691，无法访问内网 OA 与 Git 服务",
    "priority": 3,
})
good, body = ok(r)
ticket = body.get("data") or {}
tid = ticket.get("id")
check("员工创建工单成功", good and tid, body)
check("初始状态待处理 + SLA 已计算截止时间", ticket.get("status") == 0 and ticket.get("dueTime"), ticket)

print("== 3. 数据权限与抢单池 ==")
r = c.get("/api/tickets", headers=H(emp_t), params={"scope": "all"})
check("员工不能越权查全部工单(40300)", r.json()["code"] == 40300, r.text[:120])
r = c.get("/api/tickets/pool", headers=H(eng_t))
good, body = ok(r)
check("工程师可查看抢单池", good, body)
r = c.get("/api/tickets/pool", headers=H(emp_t))
check("员工访问抢单池被拒(40300)", r.json()["code"] == 40300)
r = c.get("/api/tickets", headers=H(sup_t), params={"scope": "all", "size": 5})
good, body = ok(r)
check("主管查看全部工单", good and body["data"]["total"] >= 1, body)

print("== 4. 指派 → 抢单池外的生命周期 ==")
r = c.post(f"/api/tickets/{tid}/assign", headers=H(sup_t), json={"handlerId": eng_u["id"], "remark": "网络组处理"})
good, body = ok(r)
check("主管指派给工程师(0→1)", good and body["data"]["status"] == 1 and body["data"]["firstResponseTime"], body)
r = c.post(f"/api/tickets/{tid}/assign", headers=H(eng_t), json={"handlerId": eng_u["id"]})
check("工程师指派被拒(40300)", r.json()["code"] == 40300)

print("== 5. 评论 / 内部备注 / 通知 ==")
r = c.post(f"/api/tickets/{tid}/comments", headers=H(emp_t), json={"content": "现在还是连不上", "internal": False})
check("报单人发公开回复", ok(r)[0], r.text[:120])
r = c.post(f"/api/tickets/{tid}/comments", headers=H(eng_t), json={"content": "内部备注：先检查账号是否锁定 @employee", "internal": True})
check("工程师发内部备注", ok(r)[0], r.text[:120])
r = c.get(f"/api/tickets/{tid}/comments", headers=H(emp_t))
emp_comments = r.json()["data"]
check("报单人看不到内部备注", all(not x["internal"] for x in emp_comments), emp_comments)
r = c.get(f"/api/tickets/{tid}/comments", headers=H(eng_t))
check("工程师能看到内部备注", any(x["internal"] for x in r.json()["data"]))
r = c.get("/api/notifications/unread-count", headers=H(emp_t))
check("通知未读数接口可用", ok(r)[0], r.text[:120])

print("== 6. 解决 → 驳回 → 再解决 → 验收 → 评价 → 重开 ==")
r = c.post(f"/api/tickets/{tid}/resolve", headers=H(eng_t), json={"remark": "已重置 VPN 客户端配置"})
check("工程师提交解决(1→2)", ok(r)[0] and r.json()["data"]["status"] == 2, r.text[:160])
r = c.post(f"/api/tickets/{tid}/reject", headers=H(emp_t), json={"remark": "仍然报错"})
check("报单人驳回(2→1, 重开次数+1)", ok(r)[0] and r.json()["data"]["status"] == 1 and r.json()["data"]["reopenCount"] == 1, r.text[:160])
r = c.post(f"/api/tickets/{tid}/resolve", headers=H(eng_t), json={"remark": "已更换接入网关并验证"})
check("再次提交解决成功", ok(r)[0] and r.json()["data"]["status"] == 2, r.text[:160])
r = c.post(f"/api/tickets/{tid}/accept", headers=H(emp_t))
check("报单人验收通过(2→3)", ok(r)[0] and r.json()["data"]["status"] == 3, r.text[:160])
r = c.post(f"/api/tickets/{tid}/rate", headers=H(emp_t), json={"satisfaction": 5, "tags": "响应快,解决彻底"})
check("报单人评价 5 星", ok(r)[0] and r.json()["data"]["satisfaction"] == 5, r.text[:160])
r = c.post(f"/api/tickets/{tid}/reopen", headers=H(emp_t), json={"remark": "又出现同样问题"})
check("已解决工单重开(3→1)", ok(r)[0] and r.json()["data"]["status"] == 1 and r.json()["data"]["reopenCount"] == 2, r.text[:160])
r = c.post(f"/api/tickets/{tid}/resolve", headers=H(eng_t), json={"remark": "最终修复"})
r = c.post(f"/api/tickets/{tid}/accept", headers=H(emp_t))
r = c.post(f"/api/tickets/{tid}/close", headers=H(emp_t))
check("关闭工单(3→4)", ok(r)[0] and r.json()["data"]["status"] == 4, r.text[:160])

print("== 7. 工单 AI 面板 ==")
time.sleep(2)  # 等异步分类/向量入库完成
r = c.get(f"/api/tickets/{tid}", headers=H(sup_t))
d = r.json()["data"]
check("工单详情含 SLA/处理组/评价字段", "slaStatus" in d and "dueTime" in d and d.get("satisfaction") == 5, list(d.keys()))
r = c.post(f"/api/tickets/{tid}/ai/summary", headers=H(eng_t))
good, body = ok(r)
check("AI 摘要生成并落库", good and body["data"].get("summary"), body)
r = c.post(f"/api/tickets/{tid}/ai/suggestion", headers=H(eng_t))
good, body = ok(r)
check("AI 处理建议", good and body["data"].get("suggestion"), body)
r = c.post(f"/api/tickets/{tid}/ai/similar", headers=H(eng_t))
good, body = ok(r)
check("AI 相似工单检索", good and isinstance(body["data"], list), body)
r = c.post(f"/api/tickets/{tid}/ai/reply-draft", headers=H(eng_t))
good, body = ok(r)
check("AI 回复草稿", good and body["data"].get("draft"), body)

print("== 8. AI 会话持久化 + 赞踩 ==")
r = c.post("/api/chat/sessions", headers=H(emp_t), json={"title": "验收会话"})
good, body = ok(r)
sid = body["data"]["id"]
answer_text = ""
with c.stream("POST", f"/api/chat/sessions/{sid}/messages", headers=H(emp_t),
              json={"question": "VPN 连不上怎么排查？"}) as resp:
    for line in resp.iter_lines():
        if line.startswith("data:"):
            try:
                data = json.loads(line[5:].strip())
                if "text" in data:
                    answer_text += data["text"]
                if "answer" in data and data["answer"] and not answer_text:
                    answer_text = data["answer"]
            except Exception:
                pass
check("SSE 流式回答返回内容", len(answer_text) > 0, answer_text[:80])
r = c.get(f"/api/chat/sessions/{sid}/messages", headers=H(emp_t))
msgs = r.json()["data"]
check("会话消息已落库（user + assistant）", len(msgs) >= 2 and msgs[-1]["role"] == "assistant", [m["role"] for m in msgs])
assistant_id = msgs[-1]["id"]
r = c.post(f"/api/chat/messages/{assistant_id}/feedback", headers=H(emp_t), json={"feedback": 1})
check("回答点赞成功", ok(r)[0], r.text[:120])
r = c.get("/api/chat/sessions", headers=H(emp_t), params={"keyword": "验收"})
check("会话列表可按标题搜索", ok(r)[0] and any(s["id"] == sid for s in r.json()["data"]))
r = c.get(f"/api/chat/sessions/{sid}/messages", headers=H(eng_t))
check("他人会话不可访问(40300/40400)", r.json()["code"] in (40300, 40400), r.text[:120])

print("== 9. 知识库管理 + 检索测试 ==")
doc = ("# VPN 故障排查手册\n1. 检查本地网络是否可访问互联网。\n2. 确认 VPN 客户端版本并重新登录。\n"
       "3. 报错 691 通常为账号密码错误或账号被锁定，请联系服务台解锁。\n4. 如仍失败，尝试切换接入网关 vpn2.corp.local。\n")
r = c.post("/api/kb/documents", headers=H(sup_t),
           files={"file": ("vpn-troubleshoot.md", doc.encode("utf-8"), "text/markdown")},
           data={"category": "网络/VPN"})
good, body = ok(r)
check("主管上传知识库文档", good and body["data"].get("chunks", 0) > 0, body)
doc_id = body["data"]["id"] if good else None
r = c.get("/api/kb/documents", headers=H(emp_t))
good, body = ok(r)
check("知识库列表含新文档与元数据", good and any(x["id"] == doc_id and x["category"] == "网络/VPN" for x in body["data"]), body)
r = c.post("/api/kb/search", headers=H(emp_t), json={"question": "VPN 报错 691 怎么处理", "topK": 3})
good, body = ok(r)
check("检索测试返回 Top-K 片段", good and len(body["data"]) > 0, body)
r = c.post("/api/kb/documents", headers=H(emp_t),
           files={"file": ("x.md", b"# x\ncontent", "text/markdown")})
check("员工上传文档被拒(40300)", r.json()["code"] == 40300)
if doc_id:
    r = c.put(f"/api/kb/documents/{doc_id}/status", headers=H(sup_t), json={"status": 0})
    check("停用文档成功", ok(r)[0], r.text[:120])
    r = c.put(f"/api/kb/documents/{doc_id}/status", headers=H(sup_t), json={"status": 1})
    check("重新启用文档成功", ok(r)[0], r.text[:120])
    r = c.post(f"/api/kb/documents/{doc_id}/reindex", headers=H(sup_t))
    check("重建索引成功", ok(r)[0], r.text[:120])

print("== 10. 统计看板（MySQL 聚合 SQL） ==")
for path in ["overview", "trend?days=7", "category-dist", "priority-dist", "workload"]:
    r = c.get(f"/api/stats/{path}", headers=H(sup_t))
    good, body = ok(r)
    check(f"统计接口 {path}", good, r.text[:160])
r = c.get("/api/stats/overview", headers=H(emp_t))
check("员工访问统计被拒(40300)", r.json()["code"] == 40300)

print("== 11. 全局搜索 ==")
r = c.get("/api/search", headers=H(emp_t), params={"keyword": "VPN"})
good, body = ok(r)
check("全局搜索返回工单与文档", good and "tickets" in body["data"] and "documents" in body["data"], body)

print("== 12. 管理后台（用户/角色/SLA/审计/AI 日志） ==")
r = c.get("/api/admin/users", headers=H(admin_t), params={"size": 5})
good, body = ok(r)
check("管理员分页查看用户", good and body["data"]["total"] >= 4, body)
r = c.post("/api/admin/users", headers=H(admin_t), json={
    "username": f"verify_{int(time.time()) % 100000}", "password": "verify123",
    "nickname": "验收用户", "role": 2, "deptId": 2})
good, body = ok(r)
check("管理员创建工程师账号", good, body)
r = c.get("/api/admin/roles", headers=H(admin_t))
good, body = ok(r)
check("角色列表含权限点", good and len(body["data"]) == 4 and all("perms" in x for x in body["data"]), body)
r = c.get("/api/admin/permissions", headers=H(admin_t))
# v3.0/v3.1 新增 22 个权限点（23 → 45），这里按当前版本总数断言
check("权限点列表 45 个", ok(r)[0] and len(r.json()["data"]) == 45)
r = c.get("/api/admin/sla-policies", headers=H(sup_t))
check("SLA 策略列表 4 条", ok(r)[0] and len(r.json()["data"]) == 4)
r = c.get("/api/admin/audit-logs", headers=H(sup_t), params={"size": 5})
good, body = ok(r)
check("审计日志可查", good and body["data"]["total"] > 0, body)
r = c.get("/api/admin/ai/logs", headers=H(admin_t), params={"size": 5})
good, body = ok(r)
check("AI 调用日志有记录", good and body["data"]["total"] > 0, body)
r = c.post("/api/admin/ai/reindex-tickets", headers=H(admin_t))
good, body = ok(r)
check("存量已解决工单写入向量库", good, body)

print("== 13. Agent 健康检查 ==")
r = httpx.get(f"{AGENT}/health", timeout=10)
check("Agent /health 正常", r.status_code == 200 and r.json().get("qdrant_ok"), r.text[:120])

print(f"\n合计 PASS={len(passed)} FAIL={len(failed)}")
if failed:
    print("失败项：", failed)
    sys.exit(1)
