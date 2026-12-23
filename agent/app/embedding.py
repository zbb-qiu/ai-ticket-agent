"""Embedding 客户端：默认调用百炼 OpenAI 兼容的 /embeddings 接口（qwen3.7-text-embedding，1024 维）。

为什么不用 fastembed 本地模型：当前网络访问 huggingface.co 不可达、hf-mirror 触发限流（429），
本地模型下载不可靠；改用同一把 Key 的远程 Embedding 接口，零本地模型体积、零下载问题。
无 Key / MOCK_LLM=true 时退化为确定性哈希向量，保证离线也能跑通全链路（仅用于测试，不具备语义能力）。
"""
import hashlib
import math

import httpx

from .config import Settings


class Embedder:
    def __init__(self, settings: Settings):
        self.s = settings

    @property
    def mocked(self) -> bool:
        return self.s.use_mock_embedding

    def embed(self, texts: list[str]) -> list[list[float]]:
        if not texts:
            return []
        if self.mocked:
            return [self._fake(t) for t in texts]
        headers = {"Authorization": f"Bearer {self.s.embed_api_key}", "Content-Type": "application/json"}
        out: list[list[float]] = []
        # 百炼文本向量接口单次最多 10 条，按 10 分批
        for i in range(0, len(texts), 10):
            batch = texts[i:i + 10]
            resp = httpx.post(
                f"{self.s.embed_base_url}/embeddings",
                headers=headers,
                json={"model": self.s.embed_model, "input": batch},
                timeout=60.0,
            )
            if resp.status_code != 200:
                raise RuntimeError(f"Embedding 接口失败: {resp.status_code} {resp.text[:200]}")
            data = sorted(resp.json()["data"], key=lambda d: d["index"])
            out.extend(d["embedding"] for d in data)
        return out

    def _fake(self, text: str) -> list[float]:
        """把文本映射成固定维度的单位向量（同一个文本每次结果一致，便于测试可重复）。"""
        vec = []
        seed = text.encode("utf-8")
        for i in range(self.s.embed_dim):
            digest = hashlib.sha256(seed + i.to_bytes(4, "big")).digest()
            vec.append((int.from_bytes(digest[:4], "big") / 2**31) - 1.0)
        norm = math.sqrt(sum(v * v for v in vec)) or 1.0
        return [v / norm for v in vec]
