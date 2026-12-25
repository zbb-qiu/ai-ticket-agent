"""评测指标计算单测：验证召回率@k / MRR / 拒答准确率 / 综合准确率口径。"""
import importlib.util
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent


def _load_eval_module():
    spec = importlib.util.spec_from_file_location("eval_qa", ROOT / "scripts" / "eval_qa.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _items():
    return json.loads((ROOT / "agent" / "eval" / "qa_set.json").read_text(encoding="utf-8"))["items"]


def test_metrics_perfect_retrieval():
    mod = _load_eval_module()
    results = []
    for i in _items():
        if i["answerable"]:
            results.append({**i, "hits": [{"doc_name": i["expected_doc"], "chunk_index": 0, "score": 0.9}]})
        else:
            results.append({**i, "hits": []})
    m = mod.compute_metrics(results, 4)
    assert m["recall_at_k"] == 1.0
    assert m["top1_accuracy"] == 1.0
    assert m["mrr"] == 1.0
    assert m["refusal_accuracy"] == 1.0
    assert m["overall_accuracy"] == 1.0


def test_metrics_rank_two_counts_for_recall_not_top1():
    mod = _load_eval_module()
    items = [
        {"id": "p1", "question": "q", "expected_doc": "a.md", "answerable": True,
         "hits": [{"doc_name": "b.md"}, {"doc_name": "a.md"}]},
        {"id": "p2", "question": "q", "expected_doc": "a.md", "answerable": True, "hits": []},
        {"id": "n1", "question": "q", "expected_doc": None, "answerable": False,
         "hits": [{"doc_name": "a.md"}]},
    ]
    m = mod.compute_metrics(items, 4)
    assert m["recall_at_k"] == 0.5
    assert m["top1_accuracy"] == 0.0
    assert m["mrr"] == 0.25
    assert m["refusal_accuracy"] == 0.0
    assert m["overall_accuracy"] == round(1 / 3, 10) or abs(m["overall_accuracy"] - 1 / 3) < 1e-9
    assert len(m["pos_failures"]) == 1 and len(m["neg_failures"]) == 1
