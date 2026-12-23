"""LangGraph 状态图：工单分类（classify）与对话问答（chat：规则路由 → RAG / 工具调用）共用一张图。

设计要点：
- 入口条件边按 mode 分流：建单异步分类走 classify；AI 对话走 route。
- 对话意图用规则判断（省一次大模型调用与额度）：提到「工单/用户 + 数字」走工具分支，其余走 RAG 问答。
- RAG 检索为空时不调用大模型，直接回复未找到（防幻觉）；工具调用最多 3 轮，防死循环。
"""
import json
import re
from typing import Annotated, Any, TypedDict

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage
from langchain_openai import ChatOpenAI
from langgraph.graph import END, StateGraph
from langgraph.graph.message import add_messages

from .config import Settings
from .tools import TOOL_SCHEMAS, BackendTools
from .vectorstore import VectorStore

CATEGORIES = ["网络/VPN", "账号权限", "硬件设备", "软件应用", "邮箱/OA", "数据库", "其他"]
MAX_TOOL_ROUNDS = 3
TOOL_INTENT_RE = re.compile(r"(工单|ticket)\s*#?\d+|(用户|user|工程师|账号)\s*#?\d+", re.IGNORECASE)

CLASSIFY_PROMPT = (
    "你是 IT 运维工单分类助手。根据工单标题和描述，从以下类别中选择最合适的一个：\n"
    + "、".join(CATEGORIES)
    + "\n只输出 JSON，不要输出其它内容，格式："
    '{"category": "类别", "confidence": 0.0到1.0的数字, "summary": "一句话摘要"}'
)

ANSWER_PROMPT = (
    "你是企业 IT 运维知识库助手。请严格依据下面【知识库内容】回答用户问题：\n"
    "1. 只使用知识库内容，不要编造；\n"
    "2. 如果知识库内容不足以回答，直接回复「知识库中未找到相关内容，建议转人工处理」；\n"
    "3. 回答结尾用「来源：文档名#段落序号」标注引用。"
)

AGENT_PROMPT = (
    "你是企业 IT 运维智能助手。\n"
    "1. 需要查询工单或用户信息时，调用提供的工具，不要凭空猜测；\n"
    "2. 回答只能依据【知识库内容】和【工具返回结果】，两者都没有时直接回复「知识库中未找到相关内容，建议转人工处理」；\n"
    "3. 回答简洁，必要时标注来源。"
)

SUGGESTION_PROMPT = (
    "你是资深 IT 运维工程师。请根据【工单信息】【知识库片段】【相似历史工单】给出可执行的排查与处理建议。\n"
    "要求：只输出 JSON，不要输出其它内容，格式："
    '{"suggestion": "总体处理建议（80 字以内）", "steps": ["步骤1", "步骤2", "步骤3"]}；'
    "内容必须有依据，不要编造知识库与历史工单中没有的信息。"
)

REPLY_DRAFT_PROMPT = (
    "你是 IT 运维工程师，请针对工单生成一段专业、礼貌、可直接发送给报单人的中文回复草稿，"
    "包含当前处理进展、原因说明与后续步骤，150 字以内。只输出回复正文，不要输出标题或解释。"
)

SUMMARY_PROMPT = (
    "请把工单标题与描述压缩成不超过 3 行的中文摘要，每行一个要点，使用「1. 2. 3.」编号，不要输出其它内容。"
)


class AgentState(TypedDict, total=False):
    mode: str                 # classify | chat
    title: str
    description: str
    question: str
    intent: str               # qa | tool | unknown
    context: list[dict[str, Any]]
    sources: list[dict[str, Any]]
    messages: Annotated[list, add_messages]
    tool_rounds: int
    answer: str
    category: str
    confidence: float


def _context_block(context: list[dict]) -> str:
    if not context:
        return "【知识库内容】（空）"
    lines = ["【知识库内容】"]
    for i, c in enumerate(context, 1):
        lines.append(f"[{i}] 来源：{c['doc_name']}#{c['chunk_index']}\n{c['content']}")
    return "\n".join(lines)


class AgentEngine:
    def __init__(self, settings: Settings, store: VectorStore, tools: BackendTools):
        self.s = settings
        self.store = store
        self.tools = tools
        self.llm = None
        if not settings.use_mock:
            self.llm = ChatOpenAI(
                model=settings.model,
                api_key=settings.api_key,
                base_url=settings.base_url,
                temperature=0.2,
                timeout=60,
                max_retries=1,
            )
        self.graph = self._build()

    # ---------- 节点 ----------
    def _classify(self, state: AgentState) -> dict:
        title, desc = state.get("title", ""), state.get("description", "")
        if self.s.use_mock:
            return self._mock_classify(title + " " + desc)
        resp = self.llm.invoke([
            SystemMessage(content=CLASSIFY_PROMPT),
            HumanMessage(content=f"标题：{title}\n描述：{desc}"),
        ])
        text = resp.content if isinstance(resp.content, str) else str(resp.content)
        try:
            cleaned = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.MULTILINE).strip()
            data = json.loads(cleaned)
            category = data.get("category", "其他")
            if category not in CATEGORIES:
                category = "其他"
            return {"category": category, "confidence": float(data.get("confidence", 0.5)), "answer": data.get("summary", "")}
        except Exception:
            # 模型没按 JSON 输出时兜底为「其他」，不让分类失败阻塞工单
            return {"category": "其他", "confidence": 0.3, "answer": text[:100]}

    def _mock_classify(self, text: str) -> dict:
        rules = [("VPN", "网络/VPN"), ("网络", "网络/VPN"), ("密码", "账号权限"), ("权限", "账号权限"),
                 ("打印机", "硬件设备"), ("电脑", "硬件设备"), ("邮箱", "邮箱/OA"), ("数据库", "数据库")]
        for kw, cat in rules:
            if kw in text:
                return {"category": cat, "confidence": 0.9, "answer": f"Mock 分类：{cat}"}
        return {"category": "其他", "confidence": 0.5, "answer": "Mock 分类：其他"}

    def _route(self, state: AgentState) -> dict:
        question = (state.get("question") or "").strip()
        if not question:
            return {"intent": "unknown"}
        if TOOL_INTENT_RE.search(question):
            return {"intent": "tool"}
        return {"intent": "qa"}

    def _retrieve(self, state: AgentState) -> dict:
        hits = self.store.search(state.get("question", ""))
        sources = [
            {"doc_name": h["doc_name"], "chunk_index": h["chunk_index"], "score": h["score"], "snippet": h["content"][:80]}
            for h in hits
        ]
        return {"context": hits, "sources": sources}

    def _answer(self, state: AgentState) -> dict:
        context = state.get("context") or []
        if self.s.use_mock:
            return {"answer": f"（Mock 回答）根据知识库：{context[0]['content'][:60] if context else '无相关内容'}"}
        history = [m for m in (state.get("messages") or []) if isinstance(m, (HumanMessage, AIMessage))]
        resp = self.llm.invoke([
            SystemMessage(content=ANSWER_PROMPT),
            *history,
            HumanMessage(content=f"{_context_block(context)}\n\n用户问题：{state['question']}"),
        ])
        return {"answer": resp.content if isinstance(resp.content, str) else str(resp.content)}

    def _agent(self, state: AgentState) -> dict:
        question = state.get("question", "")
        context = state.get("context") or []
        if self.s.use_mock:
            return {"answer": "（Mock 回答）工具分支：请确认工单号后重试。"}
        history = list(state.get("messages") or [])
        last = history[-1] if history else None
        # 首轮（含仅带客户端历史）：补系统提示词与当前问题；工具调用后的轮次直接沿用完整消息列表
        if last is None or (isinstance(last, AIMessage) and not last.tool_calls):
            history = [
                SystemMessage(content=f"{AGENT_PROMPT}\n\n{_context_block(context)}"),
                *history,
                HumanMessage(content=question),
            ]
        model = self.llm.bind_tools(TOOL_SCHEMAS)
        resp: AIMessage = model.invoke(history)
        return {"messages": history + [resp], "answer": "" if resp.tool_calls else (resp.content or "")}

    def _tools(self, state: AgentState) -> dict:
        messages = state.get("messages") or []
        last = messages[-1]
        new_messages = []
        for call in getattr(last, "tool_calls", []) or []:
            result = self.tools.execute(call["name"], call.get("args") or {})
            new_messages.append(ToolMessage(content=json.dumps(result, ensure_ascii=False), tool_call_id=call["id"]))
        return {"messages": new_messages, "tool_rounds": state.get("tool_rounds", 0) + 1}

    def _fallback(self, state: AgentState) -> dict:
        if state.get("intent") == "unknown":
            return {"answer": "请描述你遇到的 IT 问题，例如「VPN 连不上怎么排查」。"}
        return {"answer": "知识库中未找到相关内容，建议转人工处理。"}

    # ---------- 工单 AI 面板（非图节点，直接调 LLM） ----------
    def suggest(self, title: str, description: str, category: str,
                kb_hits: list[dict], similar: list[dict]) -> dict:
        if self.s.use_mock:
            steps = ["检查 VPN 客户端版本与配置", "确认账号状态与权限", "重连并验证网络"]
            return {"suggestion": "（Mock）建议按知识库步骤排查网络与账号配置", "steps": steps}
        kb_block = "\n".join(
            f"- {h.get('doc_name')}#{h.get('chunk_index')}: {h.get('content', '')[:200]}" for h in kb_hits
        ) or "（无）"
        sim_block = "\n".join(
            f"- #{s.get('ticket_id')} {s.get('title', '')}: {s.get('content', '')[:160]}" for s in similar
        ) or "（无）"
        prompt = (
            f"【工单信息】\n标题：{title}\n分类：{category or '未分类'}\n描述：{description}\n\n"
            f"【知识库片段】\n{kb_block}\n\n【相似历史工单】\n{sim_block}"
        )
        resp = self.llm.invoke([SystemMessage(content=SUGGESTION_PROMPT), HumanMessage(content=prompt)])
        text = resp.content if isinstance(resp.content, str) else str(resp.content)
        try:
            cleaned = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.MULTILINE).strip()
            data = json.loads(cleaned)
            return {
                "suggestion": str(data.get("suggestion", "")),
                "steps": [str(s) for s in (data.get("steps") or [])],
            }
        except Exception:
            return {"suggestion": text.strip(), "steps": []}

    def reply_draft(self, title: str, description: str, category: str, conversation: str) -> str:
        if self.s.use_mock:
            return "（Mock 草稿）您好，我们已收到您反馈的问题，正在按标准流程排查，稍后会同步处理进展，感谢您的耐心等待。"
        prompt = (
            f"【工单标题】{title}\n【分类】{category or '未分类'}\n【问题描述】{description}\n"
            + (f"【最近对话】\n{conversation}\n" if conversation else "")
            + "请生成回复草稿。"
        )
        resp = self.llm.invoke([SystemMessage(content=REPLY_DRAFT_PROMPT), HumanMessage(content=prompt)])
        return (resp.content if isinstance(resp.content, str) else str(resp.content)).strip()

    def summarize(self, title: str, description: str) -> str:
        if self.s.use_mock:
            return f"1. {title}\n2. {description[:60]}\n3. 待工程师处理"
        prompt = f"标题：{title}\n描述：{description}"
        resp = self.llm.invoke([SystemMessage(content=SUMMARY_PROMPT), HumanMessage(content=prompt)])
        return (resp.content if isinstance(resp.content, str) else str(resp.content)).strip()

    # ---------- 图 ----------
    def _after_agent(self, state: AgentState) -> str:
        messages = state.get("messages") or []
        if messages and getattr(messages[-1], "tool_calls", None) and state.get("tool_rounds", 0) < MAX_TOOL_ROUNDS:
            return "tools"
        return END

    def _after_retrieve(self, state: AgentState) -> str:
        if state.get("intent") == "qa":
            return "answer" if state.get("context") else "fallback"
        return "agent"

    def _build(self):
        g = StateGraph(AgentState)
        g.add_node("classify", self._classify)
        g.add_node("route", self._route)
        g.add_node("retrieve", self._retrieve)
        g.add_node("answer", self._answer)
        g.add_node("agent", self._agent)
        g.add_node("tools", self._tools)
        g.add_node("fallback", self._fallback)
        g.set_conditional_entry_point(
            lambda s: "classify" if s.get("mode") == "classify" else "route",
            {"classify": "classify", "route": "route"},
        )
        g.add_edge("classify", END)
        g.add_conditional_edges("route", lambda s: s.get("intent", "qa"), {"qa": "retrieve", "tool": "retrieve", "unknown": "fallback"})
        g.add_conditional_edges("retrieve", self._after_retrieve, {"answer": "answer", "agent": "agent", "fallback": "fallback"})
        g.add_edge("answer", END)
        g.add_conditional_edges("agent", self._after_agent, {"tools": "tools", END: END})
        g.add_edge("tools", "agent")
        g.add_edge("fallback", END)
        return g.compile()
