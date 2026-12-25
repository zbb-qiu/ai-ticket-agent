"""评测集完整性校验：防止改题/改文档后评测集与种子知识脱节（纯离线，不依赖服务）。"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
QA_SET = ROOT / "agent" / "eval" / "qa_set.json"
SEED_DIR = ROOT / "deploy" / "seed_kb"


def test_qa_set_matches_seed_docs():
    data = json.loads(QA_SET.read_text(encoding="utf-8"))
    items = data["items"]
    assert len(items) >= 40, "评测集题量应不少于 40 题"
    ids = [i["id"] for i in items]
    assert len(ids) == len(set(ids)), "题目标识不能重复"

    seed_docs = {p.name for p in SEED_DIR.glob("*.md")}
    assert len(seed_docs) >= 5, "种子知识文档应不少于 5 篇"

    positives = [i for i in items if i.get("answerable", True)]
    negatives = [i for i in items if not i.get("answerable", True)]
    assert len(positives) >= 30 and len(negatives) >= 8

    for item in positives:
        assert item.get("expected_doc") in seed_docs, f"{item['id']} 的期望文档不存在: {item.get('expected_doc')}"
    for item in negatives:
        assert item.get("expected_doc") is None, f"负例题不应指定 expected_doc: {item['id']}"

    # 每篇种子文档至少有 4 道正例题，保证评测覆盖
    for doc in seed_docs:
        count = sum(1 for i in positives if i.get("expected_doc") == doc)
        assert count >= 4, f"{doc} 的正例题不足 4 道（当前 {count}）"
