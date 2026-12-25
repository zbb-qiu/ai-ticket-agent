"""离线单测：检索增强（改写 / RRF 融合 / 重排阈值）与多智能体调度图，不依赖 Qdrant / 大模型 / 后端。"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.config import Settings  # noqa: E402
from app.graph import MAX_AGENT_ROUNDS, AgentEngine  # noqa: E402
from app.retrieval import is_complex, merge_hits, rerank, rule_expand  # noqa: E402


def _settings() -> Settings:
    return Settings(
        api_key="", base_url="http://localhost", model="mock",
        embed_api_key="", embed_base_url="http://localhost", embed_model="mock", embed_dim=8,
        qdrant_url="http://localhost", collection="test", rag_top_k=3, rag_min_score=0.3,
        backend_base_url="http://localhost", internal_token="test", mock_llm=True,
    )


class FakeStore:
    """按 kind 返回固定片段的假向量库：kb 无命中时可模拟知识缺口。"""

    def __init__(self, kb_hits=None, ticket_hits=None):
        self.kb_hits = kb_hits or []
        self.ticket_hits = ticket_hits or []

    def search(self, question, top_k=None, kind="kb"):
        hits = self.kb_hits if kind == "kb" else self.ticket_hits
        return [dict(h) for h in hits][: (top_k or 3)]


class FakeTools:
    def __init__(self):
        self.calls = []

    def execute(self, name, args, user_token=None):
        self.calls.append((name, args, user_token))
        return {"ticketId": args.get("ticket_id", 1), "status": 2}

    def record_kb_gap(self, question, score=0.0, user_token=None):
        return {"id": 1}


def _hit(name="vpn.md", idx=0, content="VPN 连接失败排查：检查客户端版本，错误 691 为密码错误", rrf=1.0):
    return {"doc_name": name, "chunk_index": idx, "content": content, "score": 0.02, "_rrf": rrf}


# ---------------- 检索增强 ----------------

def test_is_complex_detects_diagnostic_and_long_question():
    assert is_complex("VPN 连不上怎么排查？") is True
    assert is_complex("打印机没纸了") is False
    assert is_complex("我新装的电脑打不开公司的报销系统，一直提示证书错误，重新登录也不行") is True


def test_rule_expand_keeps_original_and_strips_punctuation():
    queries = rule_expand("VPN 连不上怎么排查？")
    assert queries[0] == "VPN 连不上怎么排查？"
    assert "VPN 连不上怎么排查" in queries


def test_merge_hits_dedups_and_fuses_multi_query_ranks():
    a = _hit("vpn.md", 0, rrf=0.0)
    b = _hit("mail.md", 0, rrf=0.0)
    merged = merge_hits([[a, b], [a]], top_k=5)
    assert len(merged) == 2
    # 两路都命中的片段融合得分更高，排第一
    assert merged[0]["doc_name"] == "vpn.md"
    assert merged[0]["_rrf"] > merged[1]["_rrf"]


def test_rerank_filters_irrelevant_chunk_by_threshold():
    relevant = _hit("vpn.md", 0, "VPN 连接失败 错误 691 密码错误", rrf=1.0)
    noise = _hit("printer.md", 0, "打印机更换硒鼓步骤", rrf=0.2)
    result = rerank("VPN 691 错误怎么处理", [relevant, noise], top_k=3, min_score=0.3)
    assert [h["doc_name"] for h in result] == ["vpn.md"]
    assert result[0]["score"] >= 0.3


# ---------------- 多智能体调度图 ----------------

def test_simple_qa_stays_on_single_agent_path():
    store = FakeStore(kb_hits=[_hit()])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "VPN 连不上", "messages": [], "tool_rounds": 0})
    assert out.get("multi") is False
    assert out["answer"]
    assert not out.get("agent_trace")  # 简单问题不进入 Supervisor，省一次大模型调用


def test_diagnostic_question_routes_through_supervisor_and_reviewer():
    store = FakeStore(kb_hits=[_hit()])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "VPN 连不上怎么排查？", "messages": [], "tool_rounds": 0})
    assert out.get("multi") is True
    agents = [t["agent"] for t in out["agent_trace"]]
    assert agents[0] == "supervisor"
    assert "diagnostic_agent" in agents
    assert agents[-1] == "reviewer"
    assert out["answer"] and out["need_human"] is False
    assert out["sources"]


def test_reviewer_degrades_to_general_advice_and_human_when_no_evidence():
    store = FakeStore(kb_hits=[], ticket_hits=[])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "VPN 连不上怎么排查？", "messages": [], "tool_rounds": 0})
    assert out["need_human"] is True
    assert out["answer_kind"] == "general"
    # 体验兜底：不是只回一句「未找到」，而是给通用排查思路 + 转人工提示
    assert "通用排查" in out["answer"] and "转人工" in out["answer"]
    assert out["agent_trace"][-1]["agent"] == "reviewer"


def test_simple_path_no_hit_gives_actionable_advice_not_bare_refusal():
    store = FakeStore(kb_hits=[], ticket_hits=[])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "打印机没纸了", "messages": [], "tool_rounds": 0})
    assert out.get("multi") is False
    assert out["need_human"] is True
    assert out["answer_kind"] == "general"
    assert "通用排查" in out["answer"]
    assert "1." in out["answer"]  # 至少给出可执行步骤


def test_reviewer_turns_bare_refusal_into_general_advice():
    # 模型拿到片段但仍输出「未找到」式拒答时，reviewer 统一降级为通用建议并转人工，避免用户只看到一句拒答
    store = FakeStore(kb_hits=[_hit()])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine._reviewer({
        "question": "VPN 连不上怎么排查？",
        "answer": "知识库中未找到相关内容，建议转人工处理。",
        "answer_kind": "kb",
        "sources": [{"doc_name": "vpn.md", "chunk_index": 0, "score": 0.6, "snippet": "..."}],
        "agent_trace": [],
    })
    assert out["answer_kind"] == "general"
    assert out["need_human"] is True
    assert "通用排查" in out["answer"] and "未找到相关内容" not in out["answer"]


def test_relaxed_search_returns_best_effort_fragment_when_strict_threshold_misses():
    # 弱相关兜底：严格阈值可能为 0，但放宽后仍应给出最相近片段（由调用方标注为弱相关）
    noise = _hit("printer.md", 0, "打印机更换硒鼓与卡纸处理步骤", rrf=0.5)
    store = FakeStore(kb_hits=[noise])
    engine = AgentEngine(_settings(), store, FakeTools())
    hits = engine._search_kb_relaxed("打印机卡纸了", top_k=2)
    assert hits and hits[0]["doc_name"] == "printer.md"


def test_supervisor_does_not_repeat_agents_and_respects_round_limit():
    store = FakeStore(kb_hits=[_hit()])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "请帮我排查工单 #12 怎么处理", "messages": [], "tool_rounds": 0})
    agents = [t["agent"] for t in out["agent_trace"]]
    # 诊断 + 工单工具各调用一次，不重复；Supervisor 轮次不超过上限
    assert agents.count("diagnostic_agent") == 1
    assert agents.count("ticket_agent") == 1
    assert agents.count("supervisor") <= MAX_AGENT_ROUNDS


def test_multi_mode_forced_even_for_short_question():
    store = FakeStore(kb_hits=[_hit()])
    engine = AgentEngine(_settings(), store, FakeTools())
    out = engine.graph.invoke({"mode": "chat", "question": "VPN 691", "messages": [], "tool_rounds": 0,
                               "force_multi": True})
    assert out.get("multi") is True
    assert any(t["agent"] == "kb_agent" for t in out["agent_trace"])


def test_ticket_agent_receives_user_token_for_scoped_tool_calls():
    # 透传用户 JWT 是「用户态鉴权」的关键：工具调用必须携带用户 token，而不是内部万能 token
    store = FakeStore(kb_hits=[_hit()])
    tools = FakeTools()
    engine = AgentEngine(_settings(), store, tools)
    out = engine.graph.invoke({"mode": "chat", "question": "工单 #12 怎么处理", "messages": [], "tool_rounds": 0,
                               "user_token": "jwt-emp-1"})
    assert out["agent_trace"]
    # Mock 模式下 ticket_agent 不真实发 HTTP，这里直接验证引擎把 token 放进了状态并向下传递
    assert out.get("user_token") == "jwt-emp-1"


def test_backend_tools_pass_user_jwt_instead_of_internal_token():
    from app.tools import BackendTools

    class FakeResp:
        status_code = 200

        def json(self):
            return {"code": 0, "data": {"ticketId": 12}}

    class FakeHttp:
        def __init__(self):
            self.last = None

        def post(self, path, json=None, headers=None):
            self.last = (path, json, headers)
            return FakeResp()

    tools = BackendTools(_settings())
    tools._http = FakeHttp()
    result = tools.execute("get_ticket_status", {"ticket_id": 12}, user_token="jwt-emp-1")
    assert result == {"ticketId": 12}
    _, _, headers = tools._http.last
    assert headers == {"Authorization": "Bearer jwt-emp-1"}  # 有用户身份时不带内部 token
