"""LangGraph 状态图：工单分类（classify）与对话问答（chat：规则路由 → RAG / 工具调用）共用一张图。

设计要点：
- 入口条件边按 mode 分流：建单异步分类走 classify；AI 对话走 route。
- 对话意图用规则判断（省一次大模型调用与额度）：提到「工单/用户 + 数字」走工具分支，其余走 RAG 问答。
- RAG 严格阈值无命中时先做弱相关兜底（明确标注），仍无依据时输出通用排查思路并提示转人工，
  既不让用户「问了个寂寞」，也不把无依据内容伪装成知识库结论；工具调用最多 3 轮，防死循环。
"""
import json
import re
from typing import Annotated, Any, TypedDict

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage
from langchain_openai import ChatOpenAI
from langgraph.graph import END, StateGraph
from langgraph.graph.message import add_messages

from .config import Settings
from .retrieval import expand_queries, is_complex, merge_hits, rerank, rule_expand
from .tools import TOOL_SCHEMAS, BackendTools
from .vectorstore import VectorStore

CATEGORIES = ["网络/VPN", "账号权限", "硬件设备", "软件应用", "邮箱/OA", "数据库", "其他"]
MAX_TOOL_ROUNDS = 3
# 多智能体最多调度轮次：Supervisor 每次决定下一个 Agent，超过则强制收口，防止循环烧 token
MAX_AGENT_ROUNDS = 4
# 模型在拿到片段后仍可能输出「未找到」式拒答；reviewer 识别到这些措辞后统一降级为通用排查建议 + 转人工
REFUSAL_MARKERS = ("知识库中未找到相关内容", "未找到相关内容", "没有找到相关", "暂无相关")
TOOL_INTENT_RE = re.compile(r"(工单|ticket)\s*#?\d+|(用户|user|工程师|账号)\s*#?\d+", re.IGNORECASE)
SUPERVISOR_PROMPT = (
    "你是 IT 运维多智能体系统的调度器。根据用户问题和已完成的步骤，决定下一步调用哪个专业 Agent：\n"
    "- kb_agent：查企业知识库（SOP/FAQ/手册）回答操作类问题；\n"
    "- ticket_agent：调用后端工具查工单/用户等实时数据；\n"
    "- diagnostic_agent：对故障做多步排查，综合知识库与相似历史工单给出步骤；\n"
    "- finish：已有足够信息，结束调度。\n"
    "只输出 JSON：{\"next\": \"kb_agent|ticket_agent|diagnostic_agent|finish\", \"reason\": \"一句话原因\"}。\n"
    "不要重复调用已经调用过的 Agent；信息不足时也要 finish，由校验环节转人工。"
)
DIAGNOSTIC_PROMPT = (
    "你是资深 IT 运维工程师。请依据【知识库片段】和【相似历史工单】，给出可执行的排查步骤与处理建议：\n"
    "1. 只使用给出的资料，不要编造资料中没有的命令、地址或结论；\n"
    "2. 资料不足时明确说明缺少什么信息，并建议转人工；\n"
    "3. 分步骤输出，结尾标注引用的知识库来源（文档名#段落序号）。"
)
# 检索不到时的兜底：不冷冰冰拒答，也不冒充知识库内容，而是给出标注清楚的通用排查思路 + 转人工入口
GENERAL_ADVICE_PROMPT = (
    "你是企业 IT 运维助手。知识库中没有检索到与该问题直接相关的内容。\n"
    "请给出通用、保守、可执行的排查建议，严格遵守：\n"
    "1. 开头先说明「知识库中暂无完全匹配的内容，以下为通用排查思路，仅供参考」；\n"
    "2. 给出 3~4 条通用自查步骤：确认具体现象与报错信息、检查账号权限、检查网络与客户端配置、收集截图日志；\n"
    "3. 不要编造公司内部地址、账号、工单号或知识库中不存在的流程；\n"
    "4. 结尾提示可以点击「转人工建单」提交工单，由工程师跟进。"
)
GENERAL_ADVICE_MOCK = (
    "知识库中暂无完全匹配的内容，以下为通用排查思路，仅供参考：\n"
    "1. 确认具体现象、报错信息与影响范围（是否只有自己出现）；\n"
    "2. 检查账号状态、权限以及网络连接是否正常；\n"
    "3. 尝试重启客户端或清理缓存，并记录报错截图/日志；\n"
    "4. 如仍无法解决，可点击下方「转人工建单」提交工单，由工程师跟进处理。"
)
AI_UNAVAILABLE_ANSWER = "AI 服务暂时不可用，请稍后重试；如急需处理，可点击下方「转人工建单」提交工单。"
# Agent 编码 → 前端展示名称（SSE agent 事件）
AGENT_LABELS = {
    "supervisor": "任务调度",
    "kb_agent": "知识库检索",
    "ticket_agent": "工单/用户查询",
    "diagnostic_agent": "诊断排查",
    "reviewer": "答案校验",
}

CLASSIFY_PROMPT = (
    "你是 IT 运维工单分类助手。根据工单标题和描述，从以下类别中选择最合适的一个：\n"
    + "、".join(CATEGORIES)
    + "\n只输出 JSON，不要输出其它内容，格式："
    '{"category": "类别", "confidence": 0.0到1.0的数字, "summary": "一句话摘要"}'
)

ANSWER_PROMPT = (
    "你是企业 IT 运维知识库助手。请严格依据下面【知识库内容】回答用户问题：\n"
    "1. 只使用知识库内容，不要编造；\n"
    "2. 如果知识库内容不足以回答，不要只回一句「未找到」：先说明缺少什么信息，再给出 2~3 条通用排查建议，并提示可转人工建单；\n"
    "3. 回答结尾用「来源：文档名#段落序号」标注引用（仅引用实际使用的知识库内容）。"
)

AGENT_PROMPT = (
    "你是企业 IT 运维智能助手。\n"
    "1. 需要查询工单或用户信息时，调用提供的工具，不要凭空猜测；\n"
    "2. 回答只能依据【知识库内容】和【工具返回结果】，两者都没有时不要编造：说明缺少什么信息，给出通用排查建议并提示可转人工；\n"
    "3. 回答简洁，必要时标注来源。"
)

SUGGESTION_PROMPT = (
    "你是资深 IT 运维工程师。请根据【工单信息】【知识库片段】【相似历史工单】给出可执行的排查与处理建议。\n"
    "要求：只输出 JSON，不要输出其它内容，格式："
    '{"suggestion": "总体处理建议（80 字以内）", "steps": ["步骤1", "步骤2", "步骤3"]}；'
    "内容必须有依据，不要编造知识库与历史工单中没有的信息；"
    "如果【知识库片段】和【相似历史工单】都为空或不足以支撑，suggestion 开头注明"
    "「知识库与历史工单暂无匹配依据，以下为通用排查建议」，并给出通用保守的自查步骤。"
)
FALLBACK_SUGGESTION = {
    "suggestion": "知识库与历史工单暂无匹配依据，以下为通用排查建议：确认现象与报错信息、检查账号权限与网络、收集日志后转人工。",
    "steps": ["确认具体现象、报错信息与影响范围", "检查账号权限、网络连接与客户端配置", "收集截图/日志，必要时转二线处理"],
}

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
    # ---- v3.3 多智能体 + 知识闭环 ----
    user_token: str           # 当前登录用户 JWT，工具调用透传给后端做权限校验
    force_multi: bool         # 请求显式要求走多智能体
    multi: bool               # 路由结果：是否走多智能体
    next_agent: str           # Supervisor 决策的下一跳
    agent_trace: list[dict[str, Any]]
    visited: list[str]
    tool_evidence: list[dict[str, Any]]
    need_human: bool
    rounds: int
    gap_score: float          # 未命中时上报的检索相关度（便于后台统计缺口热度）
    answer_kind: str          # kb 知识库回答 / kb_weak 弱相关参考 / general 通用建议 / tool 工具结果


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
            return {"intent": "unknown", "multi": False}
        intent = "tool" if TOOL_INTENT_RE.search(question) else "qa"
        # 诊断/方案类或长问题才进多智能体；显式 force_multi 时无条件进入
        multi = bool(state.get("force_multi")) or is_complex(question)
        return {"intent": intent, "multi": multi}

    def _search_kb(self, question: str, top_k: int | None = None, use_rewrite: bool = True) -> list[dict]:
        """知识库检索：查询改写（多路召回）→ RRF 融合 → 轻量重排 → 阈值过滤。

        use_rewrite=False 供评测使用：跳过查询改写，避免评测指标受大模型随机性影响。
        """
        top_k = top_k or self.s.rag_top_k
        if use_rewrite:
            llm = None if self.s.use_mock else self.llm
            queries = expand_queries(llm, question)
        else:
            queries = [question]
        hit_lists = [self.store.search(q, top_k * 2, "kb") for q in queries]
        merged = merge_hits(hit_lists, top_k * 3)
        # Mock 模式用哈希向量，无真实语义，不启用阈值过滤以免离线演示全部拒答
        min_score = 0.0 if self.s.use_mock else self.s.rag_min_score
        return rerank(question, merged, top_k, min_score)

    def _search_kb_relaxed(self, question: str, top_k: int = 2) -> list[dict]:
        """严格阈值无命中时的弱相关兜底：放宽阈值取最相近的 1~2 个片段，由调用方明确标注为弱相关。"""
        queries = rule_expand(question) or [question]
        hit_lists = [self.store.search(q, top_k * 2, "kb") for q in queries]
        merged = merge_hits(hit_lists, top_k * 2)
        return rerank(question, merged, top_k, 0.0)

    def _general_answer(self, state: AgentState) -> dict:
        """知识库无匹配时的体验兜底：不冷冰冰拒答，给标注清楚的通用排查思路 + 相似历史工单 + 转人工入口。"""
        question = state.get("question", "")
        sources: list[dict] = []
        try:
            similar = [h for h in self.store.search(question, 3, "ticket") if h.get("ticket_id") is not None]
        except Exception:
            similar = []
        for s in similar[:2]:
            sources.append({
                "doc_name": f"历史工单 #{s.get('ticket_id')}", "chunk_index": s.get("chunk_index", 0),
                "score": round(float(s.get("score", 0)), 4), "snippet": (s.get("content") or "")[:80], "kind": "ticket",
            })
        answer = GENERAL_ADVICE_MOCK
        if not self.s.use_mock and self.llm is not None:
            try:
                sim_block = "\n".join(
                    f"- #{s.get('ticket_id')} {s.get('title') or ''}: {s.get('content', '')[:160]}" for s in similar
                ) or "（无）"
                resp = self.llm.invoke([
                    SystemMessage(content=GENERAL_ADVICE_PROMPT),
                    HumanMessage(content=f"用户问题：{question}\n\n【相似历史工单】\n{sim_block}"),
                ])
                text = (resp.content if isinstance(resp.content, str) else str(resp.content)).strip()
                if text:
                    answer = text
            except Exception:
                pass
        return {"answer": answer, "sources": sources, "answer_kind": "general", "need_human": True, "gap_score": 0.0}

    def _retrieve(self, state: AgentState) -> dict:
        question = state.get("question", "")
        hits = self._search_kb(question)
        kind = "kb"
        if not hits:
            # 严格阈值无命中 → 弱相关兜底（明确标注），避免用户什么都拿不到
            hits = self._search_kb_relaxed(question)
            kind = "kb_weak" if hits else "kb"
        sources = [
            {"doc_name": h["doc_name"], "chunk_index": h["chunk_index"], "score": h["score"], "snippet": h["content"][:80]}
            for h in hits
        ]
        return {"context": hits, "sources": sources, "answer_kind": kind}

    def _answer(self, state: AgentState) -> dict:
        context = state.get("context") or []
        weak = state.get("answer_kind") == "kb_weak"
        if self.s.use_mock:
            answer = f"（Mock 回答）根据知识库：{context[0]['content'][:60] if context else '无相关内容'}"
        else:
            history = [m for m in (state.get("messages") or []) if isinstance(m, (HumanMessage, AIMessage))]
            weak_note = "\n注意：以上资料与问题的相关度较低，若不足以回答，请明确说明并给出通用排查思路，不要编造。" if weak else ""
            resp = self.llm.invoke([
                SystemMessage(content=ANSWER_PROMPT),
                *history,
                HumanMessage(content=f"{_context_block(context)}{weak_note}\n\n用户问题：{state['question']}"),
            ])
            answer = resp.content if isinstance(resp.content, str) else str(resp.content)
        if weak:
            answer = "知识库仅检索到弱相关资料，以下回答供参考：\n" + answer
        return {"answer": answer, "answer_kind": state.get("answer_kind", "kb"), "need_human": bool(weak)}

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
            result = self.tools.execute(call["name"], call.get("args") or {}, state.get("user_token"))
            new_messages.append(ToolMessage(content=json.dumps(result, ensure_ascii=False), tool_call_id=call["id"]))
        return {"messages": new_messages, "tool_rounds": state.get("tool_rounds", 0) + 1}

    def _fallback(self, state: AgentState) -> dict:
        if state.get("intent") == "unknown":
            return {"answer": "请描述你遇到的 IT 问题，例如「VPN 连不上怎么排查」；也可以直接点击下方「转人工建单」。",
                    "need_human": False, "answer_kind": "general"}
        return self._general_answer(state)

    # ---------- 多智能体节点（Supervisor + 专业 Agent + Reviewer） ----------
    def _rule_next(self, question: str, visited: list[str]) -> str:
        """无大模型/模型输出异常时的确定性路由：诊断 → 工单工具 → 知识库，已访问过的跳过。"""
        wants_diag = any(k in question for k in ("排查", "怎么处理", "如何解决", "原因", "步骤", "方案", "建议", "为什么", "怎么办"))
        if wants_diag and "diagnostic_agent" not in visited:
            return "diagnostic_agent"
        if TOOL_INTENT_RE.search(question) and "ticket_agent" not in visited:
            return "ticket_agent"
        # 诊断 Agent 已同时查过知识库与相似工单，避免重复检索；无诊断时再单独查知识库
        if "kb_agent" not in visited and "diagnostic_agent" not in visited:
            return "kb_agent"
        return "finish"

    def _decide_next(self, state: AgentState, visited: list[str]) -> str:
        question = state.get("question", "")
        if state.get("rounds", 0) >= MAX_AGENT_ROUNDS:
            return "finish"
        if self.s.use_mock:
            return self._rule_next(question, visited)
        done = "、".join(visited) if visited else "无"
        partial = (state.get("answer") or "")[:200] or "无"
        try:
            resp = self.llm.invoke([
                SystemMessage(content=SUPERVISOR_PROMPT),
                HumanMessage(content=f"用户问题：{question}\n已调用 Agent：{done}\n已有结果摘要：{partial}"),
            ])
            text = resp.content if isinstance(resp.content, str) else str(resp.content)
            cleaned = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.MULTILINE).strip()
            nxt = str(json.loads(cleaned).get("next", "")).strip()
            if nxt == "finish" or (nxt in ("kb_agent", "ticket_agent", "diagnostic_agent") and nxt not in visited):
                return nxt
        except Exception:
            pass
        return self._rule_next(question, visited)

    def _supervisor(self, state: AgentState) -> dict:
        visited = list(state.get("visited") or [])
        nxt = self._decide_next(state, visited)
        trace = list(state.get("agent_trace") or [])
        trace.append({"agent": "supervisor", "label": AGENT_LABELS["supervisor"], "detail": f"下一步：{nxt}"})
        return {"next_agent": nxt, "rounds": state.get("rounds", 0) + 1, "agent_trace": trace}

    def _kb_agent(self, state: AgentState) -> dict:
        question = state.get("question", "")
        trace = list(state.get("agent_trace") or [])
        visited = list(state.get("visited") or []) + ["kb_agent"]
        hits = self._search_kb(question)
        sources = [
            {"doc_name": h["doc_name"], "chunk_index": h["chunk_index"], "score": h["score"], "snippet": h["content"][:80]}
            for h in hits
        ]
        if not hits:
            trace.append({"agent": "kb_agent", "label": AGENT_LABELS["kb_agent"], "detail": "未命中或低于相关度阈值"})
            return {"context": [], "sources": [], "answer": "", "need_human": True, "gap_score": 0.0,
                    "agent_trace": trace, "visited": visited}
        if self.s.use_mock:
            answer = f"（Mock 回答）根据知识库：{hits[0]['content'][:60]}"
        else:
            history = [m for m in (state.get("messages") or []) if isinstance(m, (HumanMessage, AIMessage))]
            resp = self.llm.invoke([
                SystemMessage(content=ANSWER_PROMPT),
                *history,
                HumanMessage(content=f"{_context_block(hits)}\n\n用户问题：{question}"),
            ])
            answer = resp.content if isinstance(resp.content, str) else str(resp.content)
        trace.append({"agent": "kb_agent", "label": AGENT_LABELS["kb_agent"], "detail": f"命中 {len(hits)} 个片段"})
        return {"context": hits, "sources": sources, "answer": answer, "need_human": False,
                "agent_trace": trace, "visited": visited}

    def _ticket_agent(self, state: AgentState) -> dict:
        question = state.get("question", "")
        trace = list(state.get("agent_trace") or [])
        visited = list(state.get("visited") or []) + ["ticket_agent"]
        if self.s.use_mock:
            trace.append({"agent": "ticket_agent", "label": AGENT_LABELS["ticket_agent"], "detail": "Mock 工具调用"})
            return {"answer": "（Mock 回答）工具分支：请确认工单号后重试。",
                    "tool_evidence": [{"tool": "mock", "ok": True}], "need_human": False,
                    "agent_trace": trace, "visited": visited}
        token = state.get("user_token")
        history = [SystemMessage(content=AGENT_PROMPT), HumanMessage(content=question)]
        evidence: list[dict] = []
        last_ai = None
        try:
            for _ in range(MAX_TOOL_ROUNDS):
                resp = self.llm.bind_tools(TOOL_SCHEMAS).invoke(history)
                history.append(resp)
                last_ai = resp
                calls = getattr(resp, "tool_calls", None) or []
                if not calls:
                    break
                for call in calls:
                    result = self.tools.execute(call["name"], call.get("args") or {}, token)
                    evidence.append({"tool": call["name"], "ok": "error" not in result, "result": result})
                    history.append(ToolMessage(content=json.dumps(result, ensure_ascii=False), tool_call_id=call["id"]))
            if isinstance(history[-1], ToolMessage):
                # 工具结果已拿到但模型没来得及总结（达到轮次上限），补一次无工具的总结调用
                resp = self.llm.invoke(history)
                history.append(resp)
                last_ai = resp
        except Exception as e:
            trace.append({"agent": "ticket_agent", "label": AGENT_LABELS["ticket_agent"], "detail": f"工具调用失败：{e}"})
            return {"answer": "", "tool_evidence": evidence, "need_human": True, "agent_trace": trace, "visited": visited}
        answer = (last_ai.content if last_ai and isinstance(last_ai.content, str) else "") or ""
        trace.append({"agent": "ticket_agent", "label": AGENT_LABELS["ticket_agent"], "detail": f"工具调用 {len(evidence)} 次"})
        return {"answer": answer, "tool_evidence": evidence, "need_human": not bool(answer),
                "agent_trace": trace, "visited": visited}

    def _diagnostic_agent(self, state: AgentState) -> dict:
        question = state.get("question", "")
        trace = list(state.get("agent_trace") or [])
        visited = list(state.get("visited") or []) + ["diagnostic_agent"]
        hits = self._search_kb(question, 3)
        try:
            similar = [h for h in self.store.search(question, 3, "ticket") if h.get("ticket_id") is not None]
        except Exception:
            similar = []
        sources = [
            {"doc_name": h["doc_name"], "chunk_index": h["chunk_index"], "score": h["score"], "snippet": h["content"][:80]}
            for h in hits
        ]
        evidence = [{"tool": "similar_tickets", "ok": True, "count": len(similar)}] if similar else []
        if not hits and not similar:
            trace.append({"agent": "diagnostic_agent", "label": AGENT_LABELS["diagnostic_agent"], "detail": "无可用依据"})
            return {"context": [], "sources": [], "answer": "", "tool_evidence": [], "need_human": True,
                    "gap_score": 0.0, "agent_trace": trace, "visited": visited}
        if self.s.use_mock:
            answer = "（Mock 排查建议）\n1. 按知识库步骤检查配置\n2. 对照相似历史工单验证\n3. 仍失败则转人工"
        else:
            kb_block = "\n".join(f"- {h['doc_name']}#{h['chunk_index']}: {h['content'][:300]}" for h in hits) or "（无）"
            sim_block = "\n".join(
                f"- #{s.get('ticket_id')} {s.get('title') or ''}: {s.get('content', '')[:200]}" for s in similar
            ) or "（无）"
            resp = self.llm.invoke([
                SystemMessage(content=DIAGNOSTIC_PROMPT),
                HumanMessage(content=f"用户问题：{question}\n\n【知识库片段】\n{kb_block}\n\n【相似历史工单】\n{sim_block}"),
            ])
            answer = resp.content if isinstance(resp.content, str) else str(resp.content)
        trace.append({"agent": "diagnostic_agent", "label": AGENT_LABELS["diagnostic_agent"],
                      "detail": f"知识片段 {len(hits)} 个，相似工单 {len(similar)} 条"})
        return {"context": hits, "sources": sources, "answer": answer, "tool_evidence": evidence,
                "need_human": False, "agent_trace": trace, "visited": visited}

    def _reviewer(self, state: AgentState) -> dict:
        """答案校验：无答案或既无知识来源又无工具证据时，不把可能编造的内容交给用户；
        改为输出标注清楚的通用排查建议并转人工（不再只回一句「未找到」），同时记录知识缺口。"""
        answer = (state.get("answer") or "").strip()
        kind = state.get("answer_kind") or "kb"
        sources = state.get("sources") or []
        evidence = state.get("tool_evidence") or []
        need_human = bool(state.get("need_human"))
        degraded = False
        refusal = kind != "general" and any(m in answer for m in REFUSAL_MARKERS)
        if not answer or refusal or (kind != "general" and not sources and not evidence):
            general = self._general_answer(state)
            answer, need_human, degraded = general["answer"], True, True
            if general.get("sources"):
                sources = general["sources"]
            kind = "general"
        elif kind == "general":
            # 通用建议本身不是知识库结论，必须提示转人工并记录缺口
            need_human = True
        trace = list(state.get("agent_trace") or [])
        trace.append({"agent": "reviewer", "label": AGENT_LABELS["reviewer"],
                      "detail": "无知识库依据，已降级为通用建议并转人工" if degraded else
                                ("通用建议，建议转人工" if need_human else "校验通过")})
        return {"answer": answer, "need_human": need_human, "sources": sources, "answer_kind": kind, "agent_trace": trace}

    # ---------- 工单 AI 面板（非图节点，直接调 LLM） ----------
    def suggest(self, title: str, description: str, category: str,
                kb_hits: list[dict], similar: list[dict]) -> dict:
        if self.s.use_mock:
            steps = ["检查 VPN 客户端版本与配置", "确认账号状态与权限", "重连并验证网络"]
            return {"suggestion": "（Mock）建议按知识库步骤排查网络与账号配置", "steps": steps, "general": False}
        kb_block = "\n".join(
            f"- {h.get('doc_name')}#{h.get('chunk_index')}: {h.get('content', '')[:200]}" for h in kb_hits
        ) or "（无）"
        sim_block = "\n".join(
            f"- #{s.get('ticket_id')} {s.get('title', '')}: {s.get('content', '')[:160]}" for s in similar
        ) or "（无）"
        general = not kb_hits and not similar
        prompt = (
            f"【工单信息】\n标题：{title}\n分类：{category or '未分类'}\n描述：{description}\n\n"
            f"【知识库片段】\n{kb_block}\n\n【相似历史工单】\n{sim_block}"
        )
        try:
            resp = self.llm.invoke([SystemMessage(content=SUGGESTION_PROMPT), HumanMessage(content=prompt)])
            text = resp.content if isinstance(resp.content, str) else str(resp.content)
        except Exception:
            # 模型异常时不让用户点了按钮没反应：返回通用建议模板
            return {**FALLBACK_SUGGESTION, "general": True}
        try:
            cleaned = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.MULTILINE).strip()
            data = json.loads(cleaned)
            suggestion = str(data.get("suggestion", "")).strip()
            steps = [str(s) for s in (data.get("steps") or [])]
            if not suggestion and not steps:
                return {**FALLBACK_SUGGESTION, "general": True}
            return {"suggestion": suggestion or FALLBACK_SUGGESTION["suggestion"], "steps": steps, "general": general}
        except Exception:
            return {"suggestion": text.strip() or FALLBACK_SUGGESTION["suggestion"],
                    "steps": [] if text.strip() else FALLBACK_SUGGESTION["steps"], "general": general}

    def reply_draft(self, title: str, description: str, category: str, conversation: str) -> str:
        if self.s.use_mock:
            return "（Mock 草稿）您好，我们已收到您反馈的问题，正在按标准流程排查，稍后会同步处理进展，感谢您的耐心等待。"
        prompt = (
            f"【工单标题】{title}\n【分类】{category or '未分类'}\n【问题描述】{description}\n"
            + (f"【最近对话】\n{conversation}\n" if conversation else "")
            + "请生成回复草稿。"
        )
        try:
            resp = self.llm.invoke([SystemMessage(content=REPLY_DRAFT_PROMPT), HumanMessage(content=prompt)])
            draft = (resp.content if isinstance(resp.content, str) else str(resp.content)).strip()
        except Exception:
            draft = ""
        # 模型异常/空结果时给可直接发送的兜底话术，避免前端「回复草稿」空白
        return draft or "您好，我们已收到您反馈的问题，正在按标准流程排查，稍后会同步处理进展，感谢您的耐心等待。"

    def summarize(self, title: str, description: str) -> str:
        if self.s.use_mock:
            return f"1. {title}\n2. {description[:60]}\n3. 待工程师处理"
        prompt = f"标题：{title}\n描述：{description}"
        try:
            resp = self.llm.invoke([SystemMessage(content=SUMMARY_PROMPT), HumanMessage(content=prompt)])
            summary = (resp.content if isinstance(resp.content, str) else str(resp.content)).strip()
        except Exception:
            summary = ""
        # 模型异常/空结果时退化为规则摘要，保证「生成摘要」按钮不空白
        return summary or f"1. {title}\n2. {(description or '')[:60]}\n3. 待工程师处理"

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
        # v3.3 多智能体节点
        g.add_node("supervisor", self._supervisor)
        g.add_node("kb_agent", self._kb_agent)
        g.add_node("ticket_agent", self._ticket_agent)
        g.add_node("diagnostic_agent", self._diagnostic_agent)
        g.add_node("reviewer", self._reviewer)
        g.set_conditional_entry_point(
            lambda s: "classify" if s.get("mode") == "classify" else "route",
            {"classify": "classify", "route": "route"},
        )
        g.add_edge("classify", END)
        # 入口分流：多智能体（诊断/方案类或显式指定）走 Supervisor，其余保持单 Agent 低成本路径
        g.add_conditional_edges(
            "route",
            lambda s: "multi" if s.get("multi") else s.get("intent", "qa"),
            {"multi": "supervisor", "qa": "retrieve", "tool": "retrieve", "unknown": "fallback"},
        )
        g.add_conditional_edges("retrieve", self._after_retrieve, {"answer": "answer", "agent": "agent", "fallback": "fallback"})
        g.add_edge("answer", END)
        g.add_conditional_edges("agent", self._after_agent, {"tools": "tools", END: END})
        g.add_edge("tools", "agent")
        g.add_edge("fallback", END)
        # Supervisor 调度：专业 Agent 执行完回到 Supervisor 决定下一跳，finish 后进 Reviewer 校验
        g.add_conditional_edges(
            "supervisor",
            lambda s: s.get("next_agent", "finish"),
            {"kb_agent": "kb_agent", "ticket_agent": "ticket_agent",
             "diagnostic_agent": "diagnostic_agent", "finish": "reviewer"},
        )
        g.add_edge("kb_agent", "supervisor")
        g.add_edge("ticket_agent", "supervisor")
        g.add_edge("diagnostic_agent", "supervisor")
        g.add_edge("reviewer", END)
        return g.compile()
