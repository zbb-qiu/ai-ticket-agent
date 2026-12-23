"""离线单测：不依赖 Qdrant / 大模型 / 后端，CI 中直接运行。"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.bm25 import Bm25Index, tokenize  # noqa: E402
from app.ingest import chunk_text  # noqa: E402


def test_chunk_text_empty():
    assert chunk_text("") == []
    assert chunk_text("   \n  ") == []


def test_chunk_text_splits_long_text_with_overlap():
    text = "\n".join(f"第{i}段：" + "内容" * 60 for i in range(10))
    chunks = chunk_text(text, size=200, overlap=20)
    assert len(chunks) > 1
    # 每个分片不超过设定上限
    assert all(len(c) <= 200 for c in chunks)


def test_chunk_text_keeps_short_text_single_chunk():
    text = "VPN 连接失败请检查账号状态。\n错误 691 通常为密码错误。"
    chunks = chunk_text(text)
    assert len(chunks) == 1
    assert "691" in chunks[0]


def test_tokenize_mixed_chinese_and_english():
    tokens = tokenize("VPN 691 错误怎么处理")
    assert "vpn" in tokens
    assert "691" in tokens
    assert "错误" in tokens


def test_bm25_doc_sparse_returns_aligned_indices_and_weights():
    index = Bm25Index()
    index.refresh([tokenize("VPN 连接失败 错误 691"), tokenize("邮箱无法登录")])
    indices, values = index.doc_sparse("VPN 错误 691")
    assert len(indices) == len(values) > 0
    assert all(isinstance(i, int) and 0 <= i < 2**31 for i in indices)
    assert all(v > 0 for v in values)
