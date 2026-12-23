"""Agent 可调用的后端 HTTP 工具（用 X-Internal-Token 鉴权，不对公网暴露）。"""
import httpx

from .config import Settings

TOOL_SCHEMAS = [
    {
        "type": "function",
        "function": {
            "name": "get_ticket_status",
            "description": "根据工单 ID 查询工单的状态、处理人、分类和优先级",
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
            "description": "根据用户 ID 查询用户的用户名和角色（不返回密码等敏感信息）",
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
        self._http = httpx.Client(base_url=settings.backend_base_url, timeout=10.0,
                                  headers={"X-Internal-Token": settings.internal_token})

    def get_ticket_status(self, ticket_id: int) -> dict:
        return self._post("/api/tools/ticket-status", {"ticketId": ticket_id})

    def get_user_info(self, user_id: int) -> dict:
        return self._post("/api/tools/user-info", {"userId": user_id})

    def execute(self, name: str, args: dict) -> dict:
        try:
            if name == "get_ticket_status":
                return self.get_ticket_status(int(args.get("ticket_id")))
            if name == "get_user_info":
                return self.get_user_info(int(args.get("user_id")))
            return {"error": f"未知工具: {name}"}
        except Exception as e:  # 工具失败要返回给模型，让它组织兜底话术，而不是让整条链路 500
            return {"error": f"工具调用失败: {e}"}

    def _post(self, path: str, body: dict) -> dict:
        resp = self._http.post(path, json=body)
        if resp.status_code != 200:
            return {"error": f"后端返回 {resp.status_code}"}
        data = resp.json()
        if data.get("code") != 0:
            return {"error": data.get("message", "后端业务错误")}
        return data.get("data") or {}
