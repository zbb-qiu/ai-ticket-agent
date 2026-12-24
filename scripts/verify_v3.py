"""v3.0 + v3.1 全链路验收脚本（真实环境：后端 8080 + Agent 8000 + MySQL/Redis/RocketMQ/MinIO/Qdrant）。

运行：agent/.venv/Scripts/python.exe scripts/verify_v3.py
覆盖：45 权限点 → 问题管理 → 审批+变更 → CMDB 成环/影响分析 → 服务目录动态表单
     → 自动化规则 → 值班技能与智能派单 → 关联/子任务/合并 → 告警 Webhook
     → 知识审核 → CSAT/CSV 导出 → 前端入口。
"""
import hashlib
import hmac
import json
import time

import httpx

BASE = "http://127.0.0.1:8080"
FRONT = "http://127.0.0.1:8088"
WEBHOOK_TOKEN = "dev-webhook-token-change-me"
c = httpx.Client(base_url=BASE, timeout=120)

passed, failed = [], []
stamp = int(time.time())


def check(name, cond, detail=""):
    if cond:
        passed.append(name)
        print(f"  [PASS] {name}")
    else:
        failed.append(name)
        print(f"  [FAIL] {name} {str(detail)[:300]}")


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


admin_t, admin_u = login("admin", "admin123")
sup_t, sup_u = login("supervisor", "supervisor123")
eng_t, eng_u = login("engineer", "engineer123")
emp_t, emp_u = login("employee", "employee123")

print("== 1. 权限点增量 ==")
check("admin 拥有 45 个权限点", len(admin_u["perms"]) == 45, len(admin_u["perms"]))
check("supervisor 有 problem/change/approval/cmdb/automation/oncall 权限",
      {"problem:manage", "change:approve", "approval:view", "cmdb:manage", "automation:view", "oncall:manage"} <= set(sup_u["perms"]))
check("employee 有 catalog:view 与 approval:view",
      {"catalog:view", "approval:view"} <= set(emp_u["perms"]))

print("== 1.1 接口限流（Redis 滑动窗口） ==")
# 用独立的 X-Forwarded-For 作为限流主体，避免影响本机 IP 后续登录
rl_headers = {"X-Forwarded-For": f"10.{stamp % 250}.{(stamp // 250) % 200}.9"}
login_codes = []
for _ in range(31):
    resp = c.post("/api/auth/login", headers=rl_headers, json={"username": "nobody_rl", "password": "bad-pass"})
    login_codes.append(resp.json().get("code"))
check("同一 IP 1 分钟内第 31 次登录被限流（42900）",
      login_codes[:30].count(40101) == 30 and login_codes[30] == 42900, login_codes[-3:])

print("== 1.2 权限变更实时生效 ==")
r = c.get("/api/admin/roles", headers=H(admin_t))
emp_role = next((x for x in (r.json().get("data") or []) if x.get("code") == "EMPLOYEE"), None)
emp_perms = list((emp_role or {}).get("perms") or [])
r = c.get("/api/automations", headers=H(emp_t))
check("变更前员工无权访问自动化规则（40300）", r.json().get("code") == 40300, r.text[:150])
r = c.put("/api/admin/roles/EMPLOYEE/permissions", headers=H(admin_t), json={"perms": emp_perms + ["automation:view"]})
check("管理员为员工角色新增权限", r.json().get("code") == 0, r.text[:150])
r = c.get("/api/automations", headers=H(emp_t))
check("不重新登录，旧 token 实时获得新权限", r.json().get("code") == 0, r.text[:150])
r = c.put("/api/admin/roles/EMPLOYEE/permissions", headers=H(admin_t), json={"perms": emp_perms})
check("管理员回收员工角色权限", r.json().get("code") == 0, r.text[:150])
r = c.get("/api/automations", headers=H(emp_t))
check("权限回收后旧 token 实时失效（40300）", r.json().get("code") == 40300, r.text[:150])

print("== 2. 问题管理 ==")
r = c.post("/api/problems", headers=H(sup_t), json={
    "title": f"VPN 网关偶发超时-{stamp}", "description": "高峰期 VPN 连接超时，影响远程办公", "priority": 2, "category": "网络/VPN"})
good, body = ok(r)
problem_id = (body.get("data") or {}).get("id")
check("主管创建问题单", good and problem_id, body)
r = c.post(f"/api/problems/{problem_id}/claim", headers=H(sup_t))
check("认领问题单（0→1）", r.json().get("code") == 0, r.text[:150])
r = c.post(f"/api/problems/{problem_id}/resolve", headers=H(sup_t), json={
    "rootCause": "VPN 网关会话表满，旧会话未及时回收", "workaround": "重启会话清理服务并扩容会话表", "knownError": True})
check("解决并填写根因（1→2）", r.json().get("code") == 0, r.text[:150])
r = c.post(f"/api/problems/{problem_id}/to-kb", headers=H(sup_t))
kb_doc_id = (r.json().get("data") or {}).get("id")
check("问题沉淀为知识草稿（待审核）", r.json().get("code") == 0 and kb_doc_id, r.text[:150])

print("== 3. 审批引擎 + 变更管理 ==")
r = c.post("/api/approval/templates", headers=H(admin_t), json={
    "name": f"验收两级变更审批-{stamp}", "bizType": "CHANGE", "description": "验收脚本创建", "enabled": True,
    "nodes": [
        {"nodeName": "部门负责人", "approverType": "USER", "approverValue": "1"},
        {"nodeName": "系统管理员", "approverType": "USER", "approverValue": "1"},
    ]})
good, body = ok(r)
template_id = ((body.get("data") or {}).get("template") or {}).get("id")
check("创建两级审批模板", good and template_id, body)
# 节点级超时配置与手动扫描入口
r = c.post("/api/approval/templates", headers=H(admin_t), json={
    "name": f"验收超时模板-{stamp}", "bizType": "CHANGE", "enabled": True,
    "nodes": [
        {"nodeName": "主管审批", "approverType": "USER", "approverValue": "1", "timeoutMinutes": 30, "timeoutAction": "REMIND"},
        {"nodeName": "管理员审批", "approverType": "USER", "approverValue": "1", "timeoutMinutes": 30, "timeoutAction": "AUTO_APPROVE"},
    ]})
timeout_nodes = (r.json().get("data") or {}).get("nodes") or []
check("审批模板节点支持超时催办/自动通过配置", r.json().get("code") == 0 and len(timeout_nodes) == 2
      and timeout_nodes[0].get("timeoutMinutes") == 30 and timeout_nodes[0].get("timeoutAction") == "REMIND"
      and timeout_nodes[1].get("timeoutAction") == "AUTO_APPROVE", r.text[:200])
r = c.post("/api/approvals/scan-timeout", headers=H(admin_t))
body = r.json()
check("审批超时扫描接口返回统计", body.get("code") == 0
      and {"scanned", "reminded", "approved", "skipped"} <= set((body.get("data") or {}).keys()), body)
r = c.post("/api/approvals/scan-timeout", headers=H(emp_t))
check("普通员工无权触发超时扫描（40300）", r.json().get("code") == 40300, r.text[:150])
r = c.post("/api/changes", headers=H(admin_t), json={
    "title": f"升级 VPN 网关-{stamp}", "description": "升级网关固件到最新稳定版", "changeType": 0, "riskLevel": 1,
    "plan": "滚动升级，逐台摘流", "rollbackPlan": "回滚旧镜像并恢复配置",
    "windowStart": "2026-12-28 22:00:00", "windowEnd": "2026-12-28 23:30:00"})
good, body = ok(r)
change_id = (body.get("data") or {}).get("id")
check("创建变更单（草稿）", good and change_id and body["data"]["status"] == 0, body)
r = c.post(f"/api/changes/{change_id}/submit", headers=H(admin_t), json={"templateId": template_id})
check("提交审批（0→1）", r.json().get("code") == 0 and r.json()["data"]["status"] == 1, r.text[:200])
r = c.get(f"/api/changes/{change_id}", headers=H(admin_t))
approval = (r.json().get("data") or {}).get("approval") or {}
instance_id = (approval.get("instance") or {}).get("id")
check("变更详情返回审批实例与节点", instance_id and len(approval.get("nodes") or []) == 2, approval)
r = c.post(f"/api/approvals/{instance_id}/approve", headers=H(admin_t), json={"comment": "一级同意"})
check("一级审批同意", r.json().get("code") == 0, r.text[:150])
r = c.post(f"/api/approvals/{instance_id}/approve", headers=H(admin_t), json={"comment": "二级同意"})
check("二级审批同意", r.json().get("code") == 0, r.text[:150])
r = c.get(f"/api/changes/{change_id}", headers=H(admin_t))
check("审批通过后变更自动变为已批准（status=2）", (r.json().get("data") or {}).get("change", {}).get("status") == 2, r.text[:200])
r = c.post(f"/api/changes/{change_id}/start", headers=H(admin_t))
check("开始实施（2→3）", r.json().get("code") == 0 and r.json()["data"]["status"] == 3, r.text[:150])
r = c.post(f"/api/changes/{change_id}/complete", headers=H(admin_t), json={"resultRemark": "升级成功，监控正常"})
check("完成变更（3→4）", r.json().get("code") == 0 and r.json()["data"]["status"] == 4, r.text[:150])

# 变更窗口冲突检测 + 变更日历
r = c.post("/api/cmdb", headers=H(admin_t), json={"name": f"冲突检测库-{stamp}", "ciType": "DB", "env": 0, "status": 0})
conflict_ci = (r.json().get("data") or {}).get("id")
r = c.post("/api/changes", headers=H(admin_t), json={
    "title": f"窗口占用变更-{stamp}", "description": "用于冲突检测", "changeType": 0, "riskLevel": 1,
    "windowStart": "2027-01-10 22:00:00", "windowEnd": "2027-01-10 23:00:00", "ciIds": [conflict_ci]})
change_a = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/changes/{change_a}/submit", headers=H(admin_t), json={"templateId": template_id})
check("配置项无冲突时提交变更成功（占用窗口）", r.json().get("code") == 0 and r.json()["data"]["status"] == 1, r.text[:200])
r = c.post("/api/changes", headers=H(admin_t), json={
    "title": f"重叠窗口变更-{stamp}", "description": "应与上一变更冲突", "changeType": 0, "riskLevel": 1,
    "windowStart": "2027-01-10 22:30:00", "windowEnd": "2027-01-10 23:30:00", "ciIds": [conflict_ci]})
change_b = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/changes/{change_b}/submit", headers=H(admin_t), json={"templateId": template_id})
check("同一配置项重叠窗口提交被拒（40906）", r.json().get("code") == 40906, r.text[:200])
r = c.post("/api/changes", headers=H(admin_t), json={
    "title": f"相邻窗口变更-{stamp}", "description": "首尾相接不算重叠", "changeType": 0, "riskLevel": 1,
    "windowStart": "2027-01-10 23:00:00", "windowEnd": "2027-01-11 00:00:00", "ciIds": [conflict_ci]})
change_c = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/changes/{change_c}/submit", headers=H(admin_t), json={"templateId": template_id})
check("相邻窗口（首尾相接）允许提交", r.json().get("code") == 0, r.text[:150])
r = c.get("/api/changes/calendar", headers=H(admin_t), params={"start": "2027-01-10 00:00:00", "end": "2027-01-11 23:59:59"})
cal = r.json().get("data") or []
check("变更日历返回时间范围内变更与影响配置项", r.json().get("code") == 0 and len(cal) >= 2 and any(x.get("ciNames") for x in cal), r.text[:200])

print("== 4. CMDB 关系成环与影响分析 ==")
r = c.post("/api/cmdb", headers=H(admin_t), json={"name": f"核心交换机-{stamp}", "ciType": "NETWORK", "env": 0, "status": 0})
ci_a = (r.json().get("data") or {}).get("id")
r = c.post("/api/cmdb", headers=H(admin_t), json={"name": f"OA 应用-{stamp}", "ciType": "APP", "env": 0, "status": 0})
ci_b = (r.json().get("data") or {}).get("id")
check("创建两个配置项（自动编号）", ci_a and ci_b, r.text[:150])
r = c.post(f"/api/cmdb/{ci_a}/relations", headers=H(admin_t), json={"targetCiId": ci_b, "relationType": 0})
good, body = ok(r)
relation_id = (body.get("data") or {}).get("id")
check("新增关系 A→B", good and relation_id, body)
r = c.post(f"/api/cmdb/{ci_b}/relations", headers=H(admin_t), json={"targetCiId": ci_a, "relationType": 0})
check("反向关系成环被拒（40006）", r.json().get("code") == 40006, r.text[:150])
r = c.get(f"/api/cmdb/{ci_b}/impact", headers=H(admin_t))
impact = r.json().get("data") or {}
check("影响分析包含上游节点", r.json().get("code") == 0 and len(impact.get("nodes") or []) >= 2, impact)
r = c.delete(f"/api/cmdb/{ci_a}", headers=H(admin_t))
check("有关联的 CI 不可删除（40904）", r.json().get("code") == 40904, r.text[:150])
r = c.delete(f"/api/cmdb/relations/{relation_id}", headers=H(admin_t))
check("删除关系成功", r.json().get("code") == 0, r.text[:150])

print("== 5. 服务目录与动态表单 ==")
r = c.post("/api/catalog/manage", headers=H(admin_t), json={
    "name": f"VPN 权限开通-{stamp}", "category": "网络与 VPN", "description": "申请 VPN 访问权限",
    "defaultPriority": 2, "enabled": True, "sort": 1,
    "formSchema": [
        {"key": "reason", "label": "申请原因", "type": "text", "required": True},
        {"key": "days", "label": "使用天数", "type": "number", "required": False},
    ]})
good, body = ok(r)
catalog_id = (body.get("data") or {}).get("id")
check("管理员创建服务目录项", good and catalog_id, body)
r = c.post("/api/tickets", headers=H(emp_t), json={"catalogId": catalog_id, "formData": {}})
check("缺必填动态字段被拒（40000）", r.json().get("code") == 40000, r.text[:150])
r = c.post("/api/tickets", headers=H(emp_t), json={"catalogId": catalog_id, "formData": {"reason": "出差需要", "days": 7}})
cat_ticket = r.json().get("data") or {}
check("带目录提单自动带入默认优先级与目录名",
      r.json().get("code") == 0 and cat_ticket.get("priority") == 2 and cat_ticket.get("catalogName"), cat_ticket)
r = c.get("/api/catalog", headers=H(emp_t))
check("员工可浏览启用目录", r.json().get("code") == 0 and any(x["id"] == catalog_id for x in r.json()["data"]), r.text[:150])

# 服务目录接入审批（SERVICE_REQUEST）
r = c.post("/api/approval/templates", headers=H(admin_t), json={
    "name": f"验收服务申请审批-{stamp}", "bizType": "SERVICE_REQUEST", "enabled": True,
    "nodes": [{"nodeName": "服务台审批", "approverType": "USER", "approverValue": "1"}]})
srv_tpl = ((r.json().get("data") or {}).get("template") or {}).get("id")
check("创建 SERVICE_REQUEST 审批模板", r.json().get("code") == 0 and srv_tpl, r.text[:150])
r = c.post("/api/catalog/manage", headers=H(admin_t), json={
    "name": f"权限开通申请-{stamp}", "category": "账号权限", "description": "需审批",
    "formSchema": [{"key": "reason", "label": "申请原因", "type": "text", "required": True}],
    "defaultPriority": 1, "approvalTemplateId": srv_tpl, "enabled": True})
approval_catalog = (r.json().get("data") or {}).get("id")
check("服务目录项绑定审批模板",
      r.json().get("code") == 0 and (r.json().get("data") or {}).get("approvalTemplateId") == srv_tpl, r.text[:150])
r = c.post("/api/tickets", headers=H(emp_t), json={"catalogId": approval_catalog, "formData": {"reason": "新员工入职"}})
ap_ticket = r.json().get("data") or {}
check("目录提单进入审批中（approvalStatus=1）",
      r.json().get("code") == 0 and ap_ticket.get("approvalStatus") == 1 and ap_ticket.get("approvalInstanceId"), r.text[:200])
r = c.get("/api/tickets/pool", headers=H(eng_t), params={"keyword": f"权限开通申请-{stamp}"})
check("审批中的工单不进入抢单池", r.json().get("code") == 0 and (r.json().get("data") or {}).get("total", 1) == 0, r.text[:150])
r = c.post(f"/api/approvals/{ap_ticket.get('approvalInstanceId')}/approve", headers=H(admin_t), json={"comment": "同意"})
check("审批通过回调推进服务申请", r.json().get("code") == 0, r.text[:150])
r = c.get(f"/api/tickets/{ap_ticket.get('id')}", headers=H(emp_t))
check("审批通过后工单进入待处理（approvalStatus=0）",
      (r.json().get("data") or {}).get("approvalStatus") == 0 and (r.json().get("data") or {}).get("status") == 0, r.text[:200])
r = c.post("/api/tickets", headers=H(emp_t), json={"catalogId": approval_catalog, "formData": {"reason": "测试驳回"}})
ap_ticket2 = r.json().get("data") or {}
r = c.post(f"/api/approvals/{ap_ticket2.get('approvalInstanceId')}/reject", headers=H(admin_t), json={"comment": "材料不全"})
check("服务申请驳回", r.json().get("code") == 0, r.text[:150])
r = c.get(f"/api/tickets/{ap_ticket2.get('id')}", headers=H(emp_t))
check("审批驳回后工单自动取消（status=4, approvalStatus=2）",
      (r.json().get("data") or {}).get("status") == 4 and (r.json().get("data") or {}).get("approvalStatus") == 2, r.text[:200])

print("== 6. 自动化规则引擎 ==")
r = c.post("/api/automations", headers=H(admin_t), json={
    "name": f"验收-紧急工单降级-{stamp}", "description": "验收脚本", "triggerEvent": "TICKET_CREATED",
    "conditions": [{"field": "priority", "op": "gte", "value": 3}],
    "actions": [{"type": "SET_PRIORITY", "params": {"priority": 0}},
                {"type": "ADD_COMMENT", "params": {"content": "自动化规则验收"}}]})
good, body = ok(r)
rule_id = (body.get("data") or {}).get("id")
check("创建自动化规则", good and rule_id, body)
r = c.post("/api/tickets", headers=H(emp_t), json={
    "title": f"自动化验收紧急工单-{stamp}", "description": "核心交换机故障", "priority": 3})
auto_ticket = (r.json().get("data") or {}).get("id")
# MQ 启用时规则在 AI 分类回写后触发，轮询等待优先级被改为 0
new_priority = None
for _ in range(15):
    time.sleep(1)
    r = c.get(f"/api/tickets/{auto_ticket}", headers=H(admin_t))
    new_priority = (r.json().get("data") or {}).get("priority")
    if new_priority == 0:
        break
check("建单后自动化规则生效（优先级 3→0）", new_priority == 0, new_priority)
r = c.get("/api/automations/logs", headers=H(admin_t), params={"ticketId": auto_ticket})
logs = r.json().get("data") or {}
check("automation_log 有执行记录", logs.get("total", 0) >= 1 and logs["records"][0]["success"] == 1, logs)
r = c.post("/api/automations/test", headers=H(admin_t), json={
    "ticketId": auto_ticket, "conditions": [{"field": "priority", "op": "eq", "value": 0}]})
check("试运行匹配返回 true", r.json().get("data", {}).get("matched") is True, r.text[:150])
r = c.put(f"/api/automations/{rule_id}/status", headers=H(admin_t), json={"enabled": False})
check("停用自动化规则", r.json().get("code") == 0, r.text[:150])

print("== 7. 值班排班、技能与智能派单 ==")
r = c.get("/api/skills", headers=H(admin_t))
skills = r.json().get("data") or []
eng_row = next((x for x in skills if x["userId"] == eng_u["id"]), None)
check("技能列表包含工程师及其处理组", eng_row is not None and eng_row.get("deptId"), skills[:2])
network_dept = eng_row["deptId"] if eng_row else None
r = c.put(f"/api/skills/{eng_u['id']}", headers=H(admin_t), json={
    "skills": [{"skillCode": "NETWORK", "skillName": "网络", "level": 3}]})
check("保存工程师技能（覆盖式）", r.json().get("code") == 0, r.text[:150])
today = time.strftime("%Y-%m-%d")
r = c.post("/api/oncall", headers=H(admin_t), json={
    "deptId": network_dept, "startDate": today, "endDate": today, "primaryUserId": eng_u["id"], "remark": "验收排班"})
good, body = ok(r)
schedule_id = (body.get("data") or {}).get("id")
check("新增今日值班排班", good and schedule_id, body)
r = c.post("/api/oncall", headers=H(admin_t), json={
    "deptId": network_dept, "startDate": today, "endDate": today, "primaryUserId": eng_u["id"]})
check("同组同日期重叠排班被拒（40905）", r.json().get("code") == 40905, r.text[:150])
r = c.post("/api/tickets", headers=H(admin_t), json={
    "title": f"智能派单验收-{stamp}", "description": "网络故障", "priority": 2, "groupId": network_dept})
assign_ticket = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/tickets/{assign_ticket}/auto-assign", headers=H(admin_t))
res = r.json().get("data") or {}
check("智能派单命中当日值班工程师", r.json().get("code") == 0 and res.get("handlerId") == eng_u["id"] and "值班" in (res.get("reason") or ""), res)
r = c.delete(f"/api/oncall/{schedule_id}", headers=H(admin_t))
check("删除排班", r.json().get("code") == 0, r.text[:150])

print("== 8. 工单关联、子任务与合并 ==")
r = c.post("/api/tickets", headers=H(emp_t), json={"title": f"主工单-邮箱异常-{stamp}", "description": "邮箱无法登录", "priority": 2})
t_main = (r.json().get("data") or {}).get("id")
r = c.post("/api/tickets", headers=H(emp_t), json={"title": f"重复工单-邮箱异常-{stamp}", "description": "邮箱无法登录", "priority": 2})
t_dup = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/tickets/{t_main}/relations", headers=H(admin_t), json={"relatedTicketId": t_dup, "relationType": 0})
check("添加工单关联", r.json().get("code") == 0, r.text[:150])
r = c.post(f"/api/tickets/{t_main}/children", headers=H(admin_t), json={
    "title": f"子任务-重置密码-{stamp}", "description": "重置邮箱密码并通知用户", "priority": 1})
child = r.json().get("data") or {}
check("创建子任务并继承父单", r.json().get("code") == 0 and child.get("parentId") == t_main, child)
r = c.post(f"/api/tickets/{t_dup}/merge", headers=H(admin_t), json={"targetTicketId": t_main, "remark": "同一故障"})
merged = r.json().get("data") or {}
check("合并重复工单（源单关闭并指向主单）",
      r.json().get("code") == 0 and merged.get("status") == 4 and merged.get("mergeIntoId") == t_main, merged)
r = c.post(f"/api/tickets/{t_dup}/assign", headers=H(admin_t), json={"groupId": 1})
check("被合并工单禁止指派（40001）", r.json().get("code") == 40001, r.text[:150])
r = c.get(f"/api/tickets/{t_main}/relations", headers=H(admin_t))
rel = r.json().get("data") or {}
check("主单关联信息包含关联/子任务/被合并来源",
      len(rel.get("relations") or []) >= 1 and len(rel.get("children") or []) >= 1 and len(rel.get("mergedFrom") or []) >= 1, rel)

print("== 9. 告警 Webhook ==")
instance = f"oa-app-verify-{stamp}"
alert_body = {
    "status": "firing",
    "alerts": [{
        "labels": {"alertname": "HighCPUVerify", "severity": "critical", "instance": instance},
        "annotations": {"summary": "CPU 持续 5 分钟超过 90%", "description": f"实例 {instance} CPU 95%"},
        "startsAt": "2026-12-23T10:00:00+08:00",
    }],
}
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Token": "wrong"}, json=alert_body)
check("错误 token 被拒（40300）", r.json().get("code") == 40300, r.text[:150])
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Token": WEBHOOK_TOKEN}, json=alert_body)
check("firing 首次自动建单", r.json().get("code") == 0 and r.json()["data"]["created"] == 1, r.text[:200])
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Token": WEBHOOK_TOKEN}, json=alert_body)
check("同告警再次 firing 不重复建单并追加评论", r.json().get("data", {}).get("created") == 0 and r.json()["data"]["commented"] == 1, r.text[:200])
resolved_body = {"status": "resolved", "alerts": [{"labels": {"alertname": "HighCPUVerify", "instance": instance},
                                                 "annotations": {"summary": "CPU 已恢复"}}]}
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Token": WEBHOOK_TOKEN}, json=resolved_body)
check("resolved 追加恢复评论", r.json().get("data", {}).get("commented") == 1, r.text[:200])
check("resolved 自动关闭告警工单", r.json().get("data", {}).get("closed") == 1, r.text[:200])
r = c.get("/api/tickets", headers=H(admin_t), params={"keyword": "HighCPUVerify", "status": 4})
check("告警工单状态已变为已关闭（4）", (r.json().get("data") or {}).get("total", 0) >= 1, r.text[:200])

# 签名模式：HMAC-SHA256(secret, timestamp + "." + rawBody)
WEBHOOK_SECRET = "dev-webhook-secret-change-me"
sig_payload = {"status": "firing", "alerts": [{
    "labels": {"alertname": "DiskFullVerify", "severity": "warning", "instance": f"db-{stamp}"},
    "annotations": {"summary": "磁盘使用率 95%"}}]}
raw = json.dumps(sig_payload, ensure_ascii=False, separators=(",", ":"))
ts = str(int(time.time()))
sig = "sha256=" + hmac.new(WEBHOOK_SECRET.encode(), f"{ts}.{raw}".encode(), hashlib.sha256).hexdigest()
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Signature": "sha256=deadbeef", "X-Webhook-Timestamp": ts,
                                           "Content-Type": "application/json"}, content=raw)
check("错误签名被拒（40300）", r.json().get("code") == 40300, r.text[:150])
old_ts = str(int(time.time()) - 3600)
old_sig = "sha256=" + hmac.new(WEBHOOK_SECRET.encode(), f"{old_ts}.{raw}".encode(), hashlib.sha256).hexdigest()
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Signature": old_sig, "X-Webhook-Timestamp": old_ts,
                                           "Content-Type": "application/json"}, content=raw)
check("过期时间戳被拒（防重放）", r.json().get("code") == 40300, r.text[:150])
r = c.post("/api/webhooks/alerts", headers={"X-Webhook-Signature": sig, "X-Webhook-Timestamp": ts,
                                           "Content-Type": "application/json"}, content=raw)
check("正确 HMAC 签名通过并建单", r.json().get("code") == 0 and r.json()["data"]["created"] == 1, r.text[:200])

print("== 10. 知识沉淀审核 ==")
r = c.post(f"/api/tickets/{t_main}/to-kb", headers=H(admin_t))
draft = r.json().get("data") or {}
check("工单沉淀生成知识草稿（reviewStatus=0）", r.json().get("code") == 0 and draft.get("reviewStatus") == 0, draft)
r = c.get("/api/kb/drafts", headers=H(admin_t))
drafts = r.json().get("data") or []
check("待审核列表包含问题与工单草稿",
      any(d["id"] == kb_doc_id for d in drafts) and any(d["id"] == draft.get("id") for d in drafts), len(drafts))
if draft.get("id"):
    r = c.post(f"/api/kb/documents/{draft['id']}/approve", headers=H(admin_t))
    body = r.json()
    check("审核通过后发布并写入向量库", body.get("code") == 0 and body["data"]["reviewStatus"] == 1, body)

print("== 11. 满意度分析与 CSV 导出 ==")
r = c.get("/api/stats/csat", headers=H(admin_t), params={"groupBy": "group"})
csat = r.json().get("data") or {}
check("CSAT 接口返回总数/均分/好评率/分布/分组行",
      r.json().get("code") == 0 and "avgScore" in csat and len(csat.get("distribution") or []) == 5 and "rows" in csat, csat)
r = c.get("/api/stats/export/tickets", headers=H(admin_t))
content = r.content
check("CSV 导出带 UTF-8 BOM 与表头", r.status_code == 200 and content[:3] == b"\xef\xbb\xbf"
      and "工单ID,标题,优先级,状态".encode("utf-8") in content, content[:80])
check("CSV Content-Type 为 text/csv", "text/csv" in r.headers.get("content-type", ""), r.headers.get("content-type"))

print("== 11.1 批量指派（后端批量接口） ==")
r = c.post("/api/tickets", headers=H(emp_t), json={
    "title": f"批量指派验收单-{stamp}", "description": "用于批量指派验收", "priority": 1})
batch_ok_ticket = (r.json().get("data") or {}).get("id")
r = c.post("/api/tickets", headers=H(emp_t), json={
    "title": f"批量指派已取消单-{stamp}", "description": "稍后取消", "priority": 1})
batch_closed_ticket = (r.json().get("data") or {}).get("id")
r = c.post(f"/api/tickets/{batch_closed_ticket}/close", headers=H(emp_t), json={"remark": "取消"})
r = c.post("/api/tickets/batch-assign", headers=H(emp_t), json={"ids": [batch_ok_ticket], "handlerId": eng_u["id"]})
check("员工调用批量指派被拒（40300）", r.json().get("code") == 40300, r.text[:150])
r = c.post("/api/tickets/batch-assign", headers=H(sup_t), json={
    "ids": [batch_ok_ticket, batch_closed_ticket, 99999999], "handlerId": eng_u["id"], "remark": "批量验收"})
batch_body = r.json().get("data") or {}
check("批量指派返回部分成功结构（1 成功 / 2 失败）",
      r.json().get("code") == 0 and batch_body.get("total") == 3 and batch_body.get("success") == 1
      and batch_body.get("failed") == 2 and len(batch_body.get("results") or []) == 3, r.text[:200])
r = c.get(f"/api/tickets/{batch_ok_ticket}", headers=H(admin_t))
check("批量指派成功的工单已进入处理中并绑定处理人",
      (r.json().get("data") or {}).get("status") == 1 and (r.json().get("data") or {}).get("handlerId") == eng_u["id"],
      r.text[:200])

print("== 12. 前端入口 ==")
r = httpx.get(FRONT, timeout=20)
check("前端 Nginx 入口可访问", r.status_code == 200 and "<div id=\"app\">" in r.text, r.status_code)

print(f"\n合计 PASS={len(passed)} FAIL={len(failed)}")
if failed:
    print("失败项：" + "; ".join(failed))
    raise SystemExit(1)
