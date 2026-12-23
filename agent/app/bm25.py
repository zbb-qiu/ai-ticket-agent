"""中文 BM25 稀疏向量：jieba 分词 + BM25 权重，索引写入 Qdrant sparse vector。

Qdrant 自托管版不内置中文分词 / BM25，所以稀疏向量在应用侧生成：
- 文档侧：BM25 的 TF 饱和 + 长度归一化权重；
- 查询侧：按全库统计的 IDF 加权；
- 两路召回后在 Qdrant 里用 RRF 融合，避免稠密向量对专有名词（如「691 错误」「VPN」）不敏感。
"""
import math
import re
import zlib
from collections import Counter

import jieba

TOKEN_RE = re.compile(r"[a-zA-Z0-9_]+|[\u4e00-\u9fff]+")
STOPWORDS = set(
    "的 了 和 是 在 有 就 不 也 都 而 及 与 着 或 把 被 对 从 到 为 以 于 中 上 下 吗 呢 啊 吧 "
    "我 你 他 她 它 我们 你们 他们 这个 那个 怎么 如何 什么 请 帮 一下 可以 能 需要 一个".split()
)


def tokenize(text: str) -> list[str]:
    tokens: list[str] = []
    for seg in TOKEN_RE.findall((text or "").lower()):
        if re.fullmatch(r"[a-z0-9_]+", seg):
            if len(seg) >= 2 or seg.isdigit():
                tokens.append(seg)
        else:
            for word in jieba.cut(seg):
                word = word.strip()
                if word and word not in STOPWORDS and not re.fullmatch(r"[\W_]+", word):
                    tokens.append(word)
    return tokens


def _index(token: str) -> int:
    # Qdrant sparse index 为 uint32，用 crc32 映射（极小概率冲突，对召回影响可忽略）
    return zlib.crc32(token.encode("utf-8")) & 0x7FFFFFFF


class Bm25Index:
    def __init__(self, k1: float = 1.5, b: float = 0.75):
        self.k1 = k1
        self.b = b
        self.n_docs = 0
        self.avgdl = 0.0
        self.df: Counter[str] = Counter()

    def refresh(self, tokenized_docs: list[list[str]]) -> None:
        """全量重建统计量（知识库规模小，每次入库/删除/启动时重算即可）。"""
        self.n_docs = len(tokenized_docs)
        self.df = Counter()
        total_len = 0
        for tokens in tokenized_docs:
            self.df.update(set(tokens))
            total_len += len(tokens)
        self.avgdl = total_len / self.n_docs if self.n_docs else 0.0

    def doc_sparse(self, text: str) -> tuple[list[int], list[float]]:
        tokens = tokenize(text)
        dl = len(tokens) or 1
        avgdl = self.avgdl or 1.0
        tf = Counter(tokens)
        indices, values = [], []
        for token, count in tf.items():
            weight = count * (self.k1 + 1) / (count + self.k1 * (1 - self.b + self.b * dl / avgdl))
            indices.append(_index(token))
            values.append(round(weight, 4))
        return indices, values

    def query_sparse(self, text: str) -> tuple[list[int], list[float]]:
        indices, values = [], []
        for token in dict.fromkeys(tokenize(text)):
            df = self.df.get(token, 0)
            idf = math.log(1 + (self.n_docs - df + 0.5) / (df + 0.5)) if self.n_docs else 1.0
            indices.append(_index(token))
            values.append(round(idf, 4))
        return indices, values
