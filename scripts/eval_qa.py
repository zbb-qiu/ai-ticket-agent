"""AI 知识库检索评测脚本：跑评测集，输出召回率@k / Top1 / MRR / 拒答准确率，并生成 Markdown 报告。

评测对象是 Agent 线上检索链路（查询改写可选 → 多路召回 → RRF 融合 → 轻量重排 → 阈值过滤），
指标口径：
- 召回率@k：positive 题期望文档出现在 Top-k 的比例（越高越不容易漏答）；
- Top1 命中率：期望文档排第一的比例；
- MRR：期望文档排名倒数的均值（越接近 1 排序越准）；
- 拒答准确率：negative 题（知识库外问题）返回 0 个片段的比例（越高越不会硬答）；
- 综合准确率：(positive 命中数 + negative 正确拒答数) / 总题数。

前置条件：后端与 Agent 已启动，并已执行 scripts/seed_kb.py 导入种子知识（或上传了自己的文档）。
运行：agent/.venv/Scripts/python.exe scripts/eval_qa.py
"""
import argparse
import json
import sys
from datetime import datetime
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_QA = ROOT / "agent" / "eval" / "qa_set.json"
DEFAULT_REPORT = ROOT / "docs" / "AI评测报告.md"


def compute_metrics(results: list[dict], top_k: int) -> dict:
    positives = [r for r in results if r.get("answerable", True)]
    negatives = [r for r in results if not r.get("answerable", True)]
    hit_k, hit_1, rr_sum = 0, 0, 0.0
    pos_failures = []
    for r in positives:
        docs = [h.get("doc_name") for h in r.get("hits") or []]
        expected = r.get("expected_doc")
        if expected in docs:
            hit_k += 1
            rank = docs.index(expected) + 1
            rr_sum += 1.0 / rank
            if rank == 1:
                hit_1 += 1
        else:
            pos_failures.append({"id": r.get("id"), "question": r.get("question"),
                                 "expected_doc": expected, "returned": docs})
    refused = 0
    neg_failures = []
    for r in negatives:
        hits = r.get("hits") or []
        if not hits:
            refused += 1
        else:
            neg_failures.append({"id": r.get("id"), "question": r.get("question"),
                                 "returned": [(h.get("doc_name"), h.get("score")) for h in hits]})
    n_pos, n_neg = len(positives), len(negatives)
    total = n_pos + n_neg
    return {
        "top_k": top_k,
        "total": total,
        "positive": n_pos,
        "negative": n_neg,
        "recall_at_k": hit_k / n_pos if n_pos else 0.0,
        "top1_accuracy": hit_1 / n_pos if n_pos else 0.0,
        "mrr": rr_sum / n_pos if n_pos else 0.0,
        "refusal_accuracy": refused / n_neg if n_neg else 0.0,
        "overall_accuracy": (hit_k + refused) / total if total else 0.0,
        "positive_hits": hit_k,
        "negative_refused": refused,
        "pos_failures": pos_failures,
        "neg_failures": neg_failures,
    }


def build_report(m: dict, health: dict, meta: dict) -> str:
    lines = [
        "# AI 知识库检索评测报告",
        "",
        f"- 运行时间：{datetime.now().strftime('%Y-%m-%d %H:%M:%S')}",
        f"- 评测集：`{meta['qa']}`（共 {m['total']} 题：positive {m['positive']} / negative {m['negative']}）",
        f"- 检索参数：top_k={m['top_k']}，查询改写={'开启' if meta['rewrite'] else '关闭'}，"
        f"mock_llm={health.get('mock_llm')}，mock_embedding={health.get('mock_embedding')}，"
        f"向量库点数={health.get('points')}",
        "",
        "## 指标",
        "",
        "| 指标 | 结果 | 口径 |",
        "|---|---|---|",
        f"| 召回率@{m['top_k']} | {m['recall_at_k']:.2%}（{m['positive_hits']}/{m['positive']}） | positive 题期望文档进入 Top-{m['top_k']} |",
        f"| Top1 命中率 | {m['top1_accuracy']:.2%} | 期望文档排第一 |",
        f"| MRR | {m['mrr']:.3f} | 期望文档排名倒数的均值 |",
        f"| 拒答准确率 | {m['refusal_accuracy']:.2%}（{m['negative_refused']}/{m['negative']}） | negative 题返回 0 片段 |",
        f"| 综合准确率 | {m['overall_accuracy']:.2%} | (positive 命中 + negative 拒答) / 总题数 |",
        "",
    ]
    if health.get("mock_llm") or health.get("mock_embedding"):
        lines += ["> 注意：当前服务运行在 Mock 模式（哈希向量无语义能力），本次指标只验证评测链路可用，不代表真实检索效果；"
                  "请配置真实 Embedding 后重跑。", ""]
    lines += ["## 失败样例", ""]
    if not m["pos_failures"] and not m["neg_failures"]:
        lines += ["无失败样例。", ""]
    if m["pos_failures"]:
        lines += [f"### positive 漏召回（{len(m['pos_failures'])}）", ""]
        for f in m["pos_failures"]:
            lines.append(f"- `{f['id']}` {f['question']} → 期望 `{f['expected_doc']}`，实际返回 {f['returned'] or '空'}")
        lines.append("")
    if m["neg_failures"]:
        lines += [f"### negative 误召回（{len(m['neg_failures'])}）", ""]
        for f in m["neg_failures"]:
            lines.append(f"- `{f['id']}` {f['question']} → 返回 {f['returned']}")
        lines.append("")
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="AI 知识库检索评测")
    parser.add_argument("--base-url", default="http://127.0.0.1:8000", help="Agent 服务地址")
    parser.add_argument("--qa", default=str(DEFAULT_QA), help="评测集 JSON 路径")
    parser.add_argument("--top-k", type=int, default=4)
    parser.add_argument("--rewrite", action="store_true", help="开启查询改写（会调用大模型，指标受随机性影响）")
    parser.add_argument("--report", default=str(DEFAULT_REPORT), help="Markdown 报告输出路径")
    parser.add_argument("--no-report", action="store_true", help="只打印不写报告")
    args = parser.parse_args()

    qa_path = Path(args.qa)
    if not qa_path.exists():
        print(f"[ERROR] 评测集不存在: {qa_path}")
        return 1
    items = json.loads(qa_path.read_text(encoding="utf-8")).get("items") or []
    if not items:
        print("[ERROR] 评测集为空")
        return 1

    client = httpx.Client(base_url=args.base_url.rstrip("/"), timeout=300)
    try:
        health = client.get("/health").json()
    except Exception as e:  # noqa: BLE001
        print(f"[ERROR] Agent 服务不可达（{args.base_url}）: {e}")
        return 1
    try:
        resp = client.post("/eval/retrieval", json={"items": items, "top_k": args.top_k, "rewrite": args.rewrite})
        resp.raise_for_status()
        payload = resp.json()
    except Exception as e:  # noqa: BLE001
        print(f"[ERROR] 调用评测接口失败: {e}")
        return 1

    metrics = compute_metrics(payload.get("results") or [], args.top_k)
    print(f"评测完成：共 {metrics['total']} 题（positive {metrics['positive']} / negative {metrics['negative']}）")
    print(f"  召回率@{args.top_k}  : {metrics['recall_at_k']:.2%} ({metrics['positive_hits']}/{metrics['positive']})")
    print(f"  Top1 命中率 : {metrics['top1_accuracy']:.2%}")
    print(f"  MRR        : {metrics['mrr']:.3f}")
    print(f"  拒答准确率  : {metrics['refusal_accuracy']:.2%} ({metrics['negative_refused']}/{metrics['negative']})")
    print(f"  综合准确率  : {metrics['overall_accuracy']:.2%}")
    if health.get("mock_llm") or health.get("mock_embedding"):
        print("  [WARN] 当前为 Mock 模式，指标仅验证链路，不代表真实检索效果")

    if not args.no_report:
        report_path = Path(args.report)
        report_path.parent.mkdir(parents=True, exist_ok=True)
        report_path.write_text(
            build_report(metrics, health, {"qa": args.qa, "rewrite": args.rewrite}), encoding="utf-8"
        )
        print(f"报告已写入: {report_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
