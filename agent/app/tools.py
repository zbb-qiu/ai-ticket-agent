"""Agent 可调用的后端 HTTP 工具。

鉴权原则（用户态透传）：
- 查询类工具优先透传当前登录用户的 JWT（Authorization: Bearer），由后端按该用户的角色/数据范围校验，
  避免 Agent 拿着内部万能 token 越权查到任意工单/用户；
- 无用户 JWT（如系统内部调用、离线脚本）时才回退 X-Internal-Token；
- 缺口上报属于系统级埋点，使用内部 token，但会附带 userId 便于运营定位。
"""
import httpx

from .config import Settings

TOOL_SCHEMAS = [
    {
        "type": "function",
        "function": {
            "name": "get_ticket_status",
            "description": "根据工单 ID 查询工单的状态、处理人、分类和优先级（只能查询当前用户有权查看的工单）",
            "parameters": {
                "type": "object",
                "properties": {"ticket_id": {"type": "integer", "description": "工单 ID"}},
                "required": ["ticket_id"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_user_info",
            "description": "根据用户 ID 查询用户的用户名和角色（普通用户只能查自己，管理员/主管可查任意用户）",
            "parameters": {
                "type": "object",
                "properties": {"user_id": {"type": "integer", "description": "用户 ID"}},
                "required": ["user_id"],
            },
        },
    },
]


class BackendTools:
    def __init__(self, settings: Settings):
        self.s = settings
        self._http = httpx.Client(base_url=settings.backend_base_url, timeout=10.0)

    def get_ticket_status(self, ticket_id: int, user_token: str | None = None) -> dict:
        return self._post("/api/tools/ticket-status", {"ticketId": ticket_id}, user_token)

    def get_user_info(self, user_id: int, user_token: str | None = None) -> dict:
        return self._post("/api/tools/user-info", {"userId": user_id}, user_token)

    def record_kb_gap(self, question: str, score: float = 0.0, user_token: str | None = None) -> dict:
        """知识缺口上报：检索未命中或低置信度时记录问题，供后台聚类补文档。"""
        return self._post("/api/tools/kb-gap", {"question": question, "score": score}, user_token)

    def execute(self, name: str, args: dict, user_token: str | None = None) -> dict:
        try:
            if name == "get_ticket_status":
                return self.get_ticket_status(int(args.get("ticket_id")), user_token)
            if name == "get_user_info":
                return self.get_user_info(int(args.get("user_id")), user_token)
            return {"error": f"未知工具: {name}"}
        except Exception as e:  # 工具失败要返回给模型，让它组织兜底话术，而不是让整条链路 500
            return {"error": f"工具调用失败: {e}"}

    def _post(self, path: str, body: dict, user_token: str | None = None) -> dict:
        headers: dict[str, str] = {}
        if user_token:
            # 有用户身份时只带用户 JWT，不带内部 token：后端会按该用户权限校验（最小权限）
            headers["Authorization"] = f"Bearer {user_token}"
        else:
            headers["X-Internal-Token"] = self.s.internal_token
        try:
            resp = self._http.post(path, json=body, headers=headers)
        except Exception as e:
            return {"error": f"后端不可达: {e}"}
        if resp.status_code != 200:
            return {"error": f"后端返回 {resp.status_code}"}
        data = resp.json()
        if data.get("code") != 0:
            return {"error": data.get("message", "后端业务错误")}
        return data.get("data") or {}
