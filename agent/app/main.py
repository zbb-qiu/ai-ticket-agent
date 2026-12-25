"""AI Agent 服务入口：FastAPI 暴露分类、RAG 对话（SSE）、工单 AI 面板与知识库管理接口。

启动：uvicorn app.main:app --host 0.0.0.0 --port 8000
"""
import asyncio
import json
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

from .bm25 import Bm25Index
from .config import load_settings
from .embedding import Embedder
from .graph import AI_UNAVAILABLE_ANSWER, AgentEngine
from .ingest import chunk_text
from .tools import BackendTools
from .vectorstore import VectorStore

settings = load_settings()
embedder = Embedder(settings)
bm25 = Bm25Index()
store = VectorStore(settings, embedder, bm25)
tools = BackendTools(settings)
engine: AgentEngine | None = None


@asynccontextmanager
async def lifespan(app: FastAPI):
    global engine
    # Qdrant 或 Embedding 暂不可用时不让服务直接起不来，健康检查里会暴露状态
    try:
        store.ensure_collection()
        store.refresh_bm25()
    except Exception as e:  # noqa: BLE001
        print(f"[warn] Qdrant 初始化失败（可稍后重试）: {e}")
    engine = AgentEngine(settings, store, tools)
    yield


app = FastAPI(title="AI Ticket Agent", lifespan=lifespan)
app.add_middleware(
    CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"],
)


class ClassifyRequest(BaseModel):
    title: str
    description: str = ""


class ChatRequest(BaseModel):
    question: str
    history: list[dict] = []
    user_token: str = ""      # 当前登录用户 JWT：工具调用时透传给后端做数据权限校验
    mode: str = "auto"        # auto：按问题复杂度决定是否走多智能体；multi：强制多智能体


class KbDocRequest(BaseModel):
    doc_name: str
    content: str
    doc_id: int | None = None
    category: str | None = None


class KbSearchRequest(BaseModel):
    question: str
    top_k: int = 5


class TicketIndexRequest(BaseModel):
    ticket_id: int
    title: str = ""
    content: str = ""


class TicketSimilarRequest(BaseModel):
    title: str
    description: str = ""
    top_k: int = 5


class TicketSuggestionRequest(BaseModel):
    title: str
    description: str = ""
    category: str = ""


class TicketDraftRequest(BaseModel):
    title: str
    description: str = ""
    category: str = ""
    conversation: str = ""


class TicketSummaryRequest(BaseModel):
    title: str
    description: str = ""


class EvalItem(BaseModel):
    id: str | None = None
    question: str
    expected_doc: str | None = None
    answerable: bool = True


class EvalRequest(BaseModel):
    items: list[EvalItem]
    top_k: int = 4
    rewrite: bool = False  # 默认关闭查询改写，保证评测可复现；开启后走完整线上检索链路


def _sse(event: str, data: dict) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


@app.get("/health")
def health():
    try:
        points = store.count()
        qdrant_ok = True
    except Exception:
        points, qdrant_ok = 0, False
    return {
        "status": "ok",
        "model": settings.model,
        "mock_llm": settings.use_mock,
        "mock_embedding": settings.use_mock_embedding,
        "embedding_model": settings.embed_model,
        "qdrant_ok": qdrant_ok,
        "points": points,
    }


@app.post("/classify")
async def classify(req: ClassifyRequest):
    result = await asyncio.to_thread(
        engine.graph.invoke, {"mode": "classify", "title": req.title, "description": req.description}
    )
    return {
        "category": result.get("category", "其他"),
        "confidence": result.get("confidence", 0.0),
        "summary": result.get("answer", ""),
        "mock": settings.use_mock,
    }


def _history_messages(history: list[dict]):
    from langchain_core.messages import AIMessage, HumanMessage

    msgs = []
    for item in (history or [])[-6:]:
        role, content = item.get("role"), item.get("content", "")
        if not content:
            continue
        if role == "assistant":
            msgs.append(AIMessage(content=content))
        elif role == "user":
            msgs.append(HumanMessage(content=content))
    return msgs


@app.post("/chat")
async def chat(req: ChatRequest):
    question = (req.question or "").strip()
    if not question:
        raise HTTPException(status_code=400, detail="问题不能为空")

    async def event_stream():
        inputs = {
            "mode": "chat",
            "question": question,
            "messages": _history_messages(req.history),
            "tool_rounds": 0,
            "user_token": req.user_token or None,
            "force_multi": req.mode == "multi",
            "agent_trace": [],
            "visited": [],
            "rounds": 0,
        }
        if settings.use_mock:
            result = await asyncio.to_thread(engine.graph.invoke, inputs)
            sources = result.get("sources") or []
            answer = result.get("answer") or ""
            need_human = bool(result.get("need_human"))
            # Mock 模式也回放调度轨迹，离线演示同样能看到「任务调度 → 诊断排查 → 答案校验」
            for item in result.get("agent_trace") or []:
                yield _sse("agent", {"agent": item.get("agent"), "label": item.get("label"),
                                     "detail": item.get("detail", "")})
            yield _sse("sources", {"sources": sources})
            for i in range(0, len(answer), 12):
                yield _sse("token", {"text": answer[i:i + 12]})
                await asyncio.sleep(0)
            yield _sse("done", {"answer": answer, "sources": sources, "need_human": need_human,
                                "answer_kind": result.get("answer_kind", ""), "mock": True})
            return

        sources: list[dict] = []
        tokens: list[str] = []
        final_answer = ""
        need_human = False
        gap_score = 0.0
        trace_sent = 0
        failed = False
        # 立即给前端一个状态标签，避免首轮路由/模型调用期间界面只有「正在思考」没有反馈
        yield _sse("agent", {"agent": "router", "label": "理解问题", "detail": "正在分析意图"})
        try:
            # messages 模式流式输出 LLM token；updates 模式拿检索来源、Agent 轨迹与最终状态
            async for mode, payload in engine.graph.astream(inputs, stream_mode=["messages", "updates"]):
                if mode == "messages":
                    chunk, meta = payload
                    # messages 模式也会把节点里回填的 System/Tool 消息吐出来，只转发模型真正生成的增量
                    from langchain_core.messages import AIMessageChunk

                    text = chunk.content if isinstance(chunk, AIMessageChunk) and isinstance(chunk.content, str) else ""
                    if text and meta.get("langgraph_node") in ("answer", "agent"):
                        tokens.append(text)
                        yield _sse("token", {"text": text})
                else:
                    for node, update in payload.items():
                        if node == "retrieve" or (node in ("kb_agent", "diagnostic_agent") and update.get("sources")):
                            sources = update.get("sources") or sources
                            yield _sse("sources", {"sources": sources})
                        trace = update.get("agent_trace") or []
                        for item in trace[trace_sent:]:
                            yield _sse("agent", {
                                "agent": item.get("agent"),
                                "label": item.get("label"),
                                "detail": item.get("detail", ""),
                            })
                        trace_sent = max(trace_sent, len(trace))
                        if update.get("need_human") is not None:
                            need_human = bool(update["need_human"])
                        if update.get("gap_score") is not None:
                            gap_score = float(update["gap_score"])
                        if node in ("answer", "agent", "fallback", "reviewer", "kb_agent", "ticket_agent", "diagnostic_agent") \
                                and update.get("answer"):
                            final_answer = update["answer"]
        except Exception as e:  # 模型/网络异常也要给用户一个可读兜底与转人工入口，而不是空白
            failed = True
            yield _sse("error", {"message": f"AI 服务异常: {e}"})
            final_answer = AI_UNAVAILABLE_ANSWER
            need_human = True

        if failed:
            # 若已流式输出部分内容，在末尾补发兜底文案，保证前端最终有完整答案可展示与落库
            tail = ("\n\n" if tokens else "") + final_answer
            for i in range(0, len(tail), 12):
                yield _sse("token", {"text": tail[i:i + 12]})
                await asyncio.sleep(0)
            tokens.append(tail)
        elif not tokens and final_answer:
            # 模型未产生流式增量（或走了多智能体聚合路径）时，按片段补发，保证前端渲染逻辑一致
            for i in range(0, len(final_answer), 12):
                yield _sse("token", {"text": final_answer[i:i + 12]})
                await asyncio.sleep(0)
        answer = "".join(tokens) or final_answer
        if need_human and not failed:
            # 知识缺口上报：记录未命中问题，供后台聚类补文档（失败不影响回答返回）；服务异常不算知识缺口
            try:
                await asyncio.to_thread(tools.record_kb_gap, question, gap_score, req.user_token or None)
            except Exception as e:  # noqa: BLE001
                print(f"[warn] 知识缺口上报失败: {e}")
        yield _sse("done", {"answer": answer, "sources": sources, "need_human": need_human})

    return StreamingResponse(event_stream(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


# ---------------- 知识库 ----------------

@app.post("/kb/documents")
async def add_document(req: KbDocRequest):
    doc_name = (req.doc_name or "").strip()
    if not doc_name:
        raise HTTPException(status_code=400, detail="doc_name 不能为空")
    chunks = chunk_text(req.content)
    if not chunks:
        raise HTTPException(status_code=400, detail="文档内容为空")
    await asyncio.to_thread(store.delete_document, doc_name)  # 同名文档覆盖更新
    extra = {"doc_id": req.doc_id, "category": req.category}
    n = await asyncio.to_thread(store.add_document, doc_name, chunks, extra)
    return {"doc_name": doc_name, "chunks": n}


@app.get("/kb/documents")
def list_documents():
    return {"documents": store.list_documents()}


@app.delete("/kb/documents/{doc_name:path}")
def delete_document(doc_name: str):
    store.delete_document(doc_name)
    return {"doc_name": doc_name, "deleted": True}


@app.post("/kb/search")
async def kb_search(req: KbSearchRequest):
    """检索测试：返回 Top-K 片段与 RRF 融合得分（仅知识库文档，不含工单）"""
    question = (req.question or "").strip()
    if not question:
        raise HTTPException(status_code=400, detail="检索问题不能为空")
    hits = await asyncio.to_thread(store.search, question, max(1, min(req.top_k, 20)), "kb")
    return {
        "hits": [
            {
                "doc_name": h["doc_name"],
                "chunk_index": h["chunk_index"],
                "content": h["content"],
                "score": h["score"],
            }
            for h in hits
        ]
    }


# ---------------- 工单 AI 面板 ----------------

@app.post("/tickets/index")
async def index_ticket(req: TicketIndexRequest):
    """已解决工单写入向量库（kind=ticket），供相似工单检索"""
    n = await asyncio.to_thread(store.add_ticket, req.ticket_id, req.title, req.content)
    return {"ticket_id": req.ticket_id, "chunks": n}


@app.post("/ticket/similar")
async def ticket_similar(req: TicketSimilarRequest):
    query = f"{req.title} {req.description}".strip()
    hits = await asyncio.to_thread(store.search, query, max(1, min(req.top_k, 10)), "ticket")
    return {
        "similar": [
            {
                "ticket_id": h.get("ticket_id"),
                "title": h.get("title") or "",
                "content": (h.get("content") or "")[:300],
                "score": h["score"],
            }
            for h in hits
            if h.get("ticket_id") is not None
        ]
    }


@app.post("/ticket/suggestion")
async def ticket_suggestion(req: TicketSuggestionRequest):
    query = f"{req.title} {req.description}".strip()
    kb_hits = await asyncio.to_thread(store.search, query, 3, "kb")
    similar_hits = await asyncio.to_thread(store.search, query, 3, "ticket")
    similar = [
        {"ticket_id": h.get("ticket_id"), "title": h.get("title") or "", "content": h.get("content", "")}
        for h in similar_hits
        if h.get("ticket_id") is not None
    ]
    result = await asyncio.to_thread(
        engine.suggest, req.title, req.description, req.category, kb_hits, similar
    )
    sources = [
        {"doc_name": h["doc_name"], "chunk_index": h["chunk_index"], "score": h["score"], "snippet": h["content"][:80]}
        for h in kb_hits
    ]
    return {
        "suggestion": result.get("suggestion", ""),
        "steps": result.get("steps", []),
        "sources": sources,
        "similar": [{"ticketId": s["ticket_id"], "title": s["title"]} for s in similar],
        "mock": settings.use_mock,
    }


@app.post("/ticket/reply-draft")
async def ticket_reply_draft(req: TicketDraftRequest):
    draft = await asyncio.to_thread(
        engine.reply_draft, req.title, req.description, req.category, req.conversation
    )
    return {"draft": draft, "mock": settings.use_mock}


@app.post("/ticket/summary")
async def ticket_summary(req: TicketSummaryRequest):
    summary = await asyncio.to_thread(engine.summarize, req.title, req.description)
    return {"summary": summary, "mock": settings.use_mock}


# ---------------- 评测（检索质量回归） ----------------

@app.post("/eval/retrieval")
async def eval_retrieval(req: EvalRequest):
    """批量跑检索评测集：复用线上 _search_kb（多路召回→RRF→重排→阈值），返回每题命中片段供脚本算指标。"""
    items = req.items[:200]
    top_k = max(1, min(req.top_k, 20))

    async def run_one(item: EvalItem):
        hits = await asyncio.to_thread(engine._search_kb, item.question, top_k, req.rewrite)
        return {
            "id": item.id,
            "question": item.question,
            "expected_doc": item.expected_doc,
            "answerable": item.answerable,
            "hits": [
                {"doc_name": h.get("doc_name"), "chunk_index": h.get("chunk_index"), "score": h.get("score")}
                for h in hits
            ],
        }

    results = await asyncio.gather(*(run_one(i) for i in items))
    return {
        "count": len(results),
        "top_k": top_k,
        "rewrite": req.rewrite,
        "mock_llm": settings.use_mock,
        "mock_embedding": settings.use_mock_embedding,
        "results": results,
    }
