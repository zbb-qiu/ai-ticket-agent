"""检索增强：查询改写（多路召回）+ RRF 融合 + 轻量重排 + 相关度阈值。

为什么不用在线 Cross-Encoder 重排：部署环境无 GPU、外网模型下载不可靠；
这里用「词项覆盖率 + 融合排名」做可解释的轻量重排，并用阈值挡住沾边但不相关的片段，
避免把噪声交给大模型硬答（知识面不全时，宁可拒答转人工也不编造）。
"""
import json
import re

from langchain_core.messages import HumanMessage, SystemMessage

from .bm25 import tokenize

MAX_REWRITE_QUERIES = 3
DIAGNOSTIC_KEYWORDS = ("排查", "怎么处理", "如何解决", "原因", "步骤", "方案", "建议", "为什么", "怎么办")

REWRITE_PROMPT = (
    "你是企业 IT 运维检索助手。把用户的口语问题改写成 2~3 条适合知识库检索的短查询：\n"
    "1. 保留专有名词、错误码、系统名（如 VPN、691、Outlook、MySQL）；\n"
    "2. 补全省略的运维术语（如「连不上」→「连接失败」）；\n"
    "3. 只输出 JSON 数组，例如 [\"VPN 连接失败 排查\", \"VPN 691 错误\"]，不要输出其它内容。"
)


def is_complex(question: str) -> bool:
    """判断是否需要走多智能体：诊断/方案类问题或长问题才进 Supervisor，简单问答保持单 Agent 省成本。"""
    q = (question or "").strip()
    if not q:
        return False
    if any(k in q for k in DIAGNOSTIC_KEYWORDS):
        return True
    return len(q) >= 30


def rule_expand(question: str) -> list[str]:
    """规则改写：原问题 + 去标点/压缩空白后的关键词版本（无大模型调用，离线可用）。"""
    q = re.sub(r"\s+", " ", question or "").strip()
    if not q:
        return []
    variants = [q]
    stripped = re.sub(r"[？?。!！，,、；;：:]+", " ", q)
    stripped = re.sub(r"\s+", " ", stripped).strip()
    if stripped and stripped != q:
        variants.append(stripped)
    return variants[:MAX_REWRITE_QUERIES]


def expand_queries(llm, question: str) -> list[str]:
    """查询改写：有可用大模型时让模型生成多路查询，失败或输出不合法时回退规则改写。"""
    fallback = rule_expand(question)
    if llm is None:
        return fallback
    try:
        resp = llm.invoke([SystemMessage(content=REWRITE_PROMPT), HumanMessage(content=question)])
        text = resp.content if isinstance(resp.content, str) else str(resp.content)
        cleaned = re.sub(r"^```(?:json)?|```$", "", text.strip(), flags=re.MULTILINE).strip()
        data = json.loads(cleaned)
        if isinstance(data, list):
            queries = []
            for item in data:
                q = str(item).strip()
                if q and q not in queries:
                    queries.append(q)
            queries = queries[:MAX_REWRITE_QUERIES]
            if queries:
                # 原问题保留为一路，避免模型改写跑偏导致漏召回
                if (question or "").strip() not in queries:
                    queries = [question.strip()] + queries[:MAX_REWRITE_QUERIES - 1]
                return queries
    except Exception:
        pass
    return fallback


def merge_hits(hit_lists: list[list[dict]], top_k: int) -> list[dict]:
    """多路召回结果按 (doc_name, chunk_index) 去重并做 RRF 融合：多路都命中的片段排更前。"""
    fused: dict[tuple, dict] = {}
    for hits in hit_lists:
        for rank, h in enumerate(hits or []):
            key = (h.get("doc_name"), h.get("chunk_index"))
            item = fused.get(key)
            if item is None:
                item = {**h, "_rrf": 0.0}
                fused[key] = item
            item["_rrf"] += 1.0 / (60 + rank + 1)
    merged = sorted(fused.values(), key=lambda x: x["_rrf"], reverse=True)
    return merged[:max(top_k, 1)]


def rerank(question: str, hits: list[dict], top_k: int, min_score: float) -> list[dict]:
    """轻量重排：0.6 * 查询词项覆盖率 + 0.4 * 归一化融合排名，低于阈值视为不相关直接丢弃。"""
    if not hits:
        return []
    q_tokens = set(tokenize(question))
    max_rrf = max((h.get("_rrf", 0.0) for h in hits), default=1.0) or 1.0
    scored = []
    for h in hits:
        content_tokens = set(tokenize(h.get("content", "")))
        coverage = len(q_tokens & content_tokens) / len(q_tokens) if q_tokens else 0.0
        relevance = 0.6 * coverage + 0.4 * (h.get("_rrf", 0.0) / max_rrf)
        if relevance >= min_score:
            clean = {k: v for k, v in h.items() if k != "_rrf"}
            clean["score"] = round(relevance, 4)
            scored.append(clean)
    scored.sort(key=lambda x: x["score"], reverse=True)
    return scored[:max(top_k, 1)]
