"""Qdrant 向量库访问层：collection 含稠密向量 dense 与稀疏向量 sparse，检索用 prefetch + RRF 融合。

payload 用 kind 区分知识库文档（kb）与已解决工单（ticket）：
- 知识库问答只检索 kind != ticket 的点（兼容 v1 没有 kind 字段的旧数据）；
- 相似工单只检索 kind == ticket 的点。
"""
import uuid
from collections import defaultdict

from qdrant_client import QdrantClient, models

from .bm25 import Bm25Index, tokenize
from .config import Settings
from .embedding import Embedder
from .ingest import chunk_text


class VectorStore:
    def __init__(self, settings: Settings, embedder: Embedder, bm25: Bm25Index):
        self.s = settings
        self.embedder = embedder
        self.bm25 = bm25
        self.client = QdrantClient(url=settings.qdrant_url, timeout=30)

    def ensure_collection(self) -> None:
        if self.client.collection_exists(self.s.collection):
            return
        self.client.create_collection(
            collection_name=self.s.collection,
            vectors_config={"dense": models.VectorParams(size=self.s.embed_dim, distance=models.Distance.COSINE)},
            sparse_vectors_config={"sparse": models.SparseVectorParams()},
        )

    def refresh_bm25(self) -> None:
        points = self._scroll_all()
        self.bm25.refresh([tokenize(p.payload.get("content", "")) for p in points])

    def add_document(self, doc_name: str, chunks: list[str], extra: dict | None = None) -> int:
        vectors = self.embedder.embed(chunks)
        points = []
        for i, (text, dense) in enumerate(zip(chunks, vectors)):
            indices, values = self.bm25.doc_sparse(text)
            payload = {"doc_name": doc_name, "chunk_index": i, "content": text, "kind": "kb"}
            if extra:
                payload.update({k: v for k, v in extra.items() if v is not None})
            points.append(
                models.PointStruct(
                    id=str(uuid.uuid4()),
                    vector={
                        "dense": dense,
                        "sparse": models.SparseVector(indices=indices, values=values),
                    },
                    payload=payload,
                )
            )
        self.client.upsert(collection_name=self.s.collection, points=points, wait=True)
        self.refresh_bm25()
        return len(points)

    def add_ticket(self, ticket_id: int, title: str, content: str) -> int:
        """已解决工单入库：doc_name=ticket#{id}，先删后加保证同一工单幂等更新"""
        doc_name = f"ticket#{ticket_id}"
        self.delete_document(doc_name)
        text = f"标题：{title}\n{content}".strip()
        chunks = chunk_text(text)
        if not chunks:
            return 0
        vectors = self.embedder.embed(chunks)
        points = []
        for i, (chunk, dense) in enumerate(zip(chunks, vectors)):
            indices, values = self.bm25.doc_sparse(chunk)
            points.append(
                models.PointStruct(
                    id=str(uuid.uuid4()),
                    vector={
                        "dense": dense,
                        "sparse": models.SparseVector(indices=indices, values=values),
                    },
                    payload={
                        "doc_name": doc_name,
                        "chunk_index": i,
                        "content": chunk,
                        "kind": "ticket",
                        "ticket_id": ticket_id,
                        "title": title,
                    },
                )
            )
        self.client.upsert(collection_name=self.s.collection, points=points, wait=True)
        self.refresh_bm25()
        return len(points)

    def search(self, question: str, top_k: int | None = None, kind: str = "kb") -> list[dict]:
        top_k = top_k or self.s.rag_top_k
        dense = self.embedder.embed([question])[0]
        prefetch = [models.Prefetch(query=dense, using="dense", limit=top_k * 2)]
        q_indices, q_values = self.bm25.query_sparse(question)
        if q_indices:
            prefetch.append(
                models.Prefetch(
                    query=models.SparseVector(indices=q_indices, values=q_values),
                    using="sparse",
                    limit=top_k * 2,
                )
            )
        query_filter = None
        if kind == "ticket":
            query_filter = models.Filter(
                must=[models.FieldCondition(key="kind", match=models.MatchValue(value="ticket"))]
            )
        elif kind == "kb":
            # 兼容旧数据：没有 kind 字段的点视为知识库文档
            query_filter = models.Filter(
                must_not=[models.FieldCondition(key="kind", match=models.MatchValue(value="ticket"))]
            )
        result = self.client.query_points(
            collection_name=self.s.collection,
            prefetch=prefetch,
            query=models.FusionQuery(fusion=models.Fusion.RRF),
            query_filter=query_filter,
            limit=top_k,
            with_payload=True,
        )
        return [
            {
                "doc_name": p.payload.get("doc_name"),
                "chunk_index": p.payload.get("chunk_index"),
                "content": p.payload.get("content", ""),
                "score": round(float(p.score), 4),
                "kind": p.payload.get("kind", "kb"),
                "ticket_id": p.payload.get("ticket_id"),
                "title": p.payload.get("title"),
            }
            for p in result.points
        ]

    def list_documents(self) -> list[dict]:
        counts: dict[str, int] = defaultdict(int)
        for p in self._scroll_all():
            if p.payload.get("kind") == "ticket":
                continue
            counts[p.payload.get("doc_name")] += 1
        return [{"doc_name": name, "chunks": n} for name, n in sorted(counts.items())]

    def delete_document(self, doc_name: str) -> None:
        self.client.delete(
            collection_name=self.s.collection,
            points_selector=models.FilterSelector(
                filter=models.Filter(
                    must=[models.FieldCondition(key="doc_name", match=models.MatchValue(value=doc_name))]
                )
            ),
            wait=True,
        )
        self.refresh_bm25()

    def count(self) -> int:
        try:
            return self.client.count(self.s.collection, exact=True).count
        except Exception:
            return 0

    def _scroll_all(self):
        points, offset = [], None
        while True:
            batch, offset = self.client.scroll(
                collection_name=self.s.collection,
                limit=256,
                offset=offset,
                with_payload=True,
                with_vectors=False,
            )
            points.extend(batch)
            if offset is None:
                break
        return points
