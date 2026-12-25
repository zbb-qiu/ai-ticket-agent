"""Agent 服务配置：全部来自环境变量 / .env，不在代码里硬编码密钥。"""
import os
from dataclasses import dataclass
from pathlib import Path

from dotenv import load_dotenv

BASE_DIR = Path(__file__).resolve().parent.parent
load_dotenv(BASE_DIR / ".env")


@dataclass(frozen=True)
class Settings:
    api_key: str
    base_url: str
    model: str
    embed_api_key: str
    embed_base_url: str
    embed_model: str
    embed_dim: int
    qdrant_url: str
    collection: str
    rag_top_k: int
    rag_min_score: float
    backend_base_url: str
    internal_token: str
    mock_llm: bool

    @property
    def use_mock(self) -> bool:
        """没有 Key 或显式开启 Mock 时走离线 Mock，保证无外网也能演示/测试。"""
        return self.mock_llm or not self.api_key

    @property
    def use_mock_embedding(self) -> bool:
        return self.mock_llm or not self.embed_api_key


def load_settings() -> Settings:
    api_key = os.getenv("DEEPSEEK_API_KEY", "").strip()
    embed_api_key = os.getenv("EMBEDDING_API_KEY", "").strip() or api_key
    embed_base_url = (
        os.getenv("EMBEDDING_BASE_URL", "").strip()
        or os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com").strip()
    )
    return Settings(
        api_key=api_key,
        base_url=os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com").strip().rstrip("/"),
        model=os.getenv("DEEPSEEK_MODEL", "deepseek-flash").strip(),
        embed_api_key=embed_api_key,
        embed_base_url=embed_base_url.rstrip("/"),
        embed_model=os.getenv("EMBEDDING_MODEL", "qwen3.7-text-embedding").strip(),
        embed_dim=int(os.getenv("EMBEDDING_DIM", "1024")),
        qdrant_url=os.getenv("QDRANT_URL", "http://127.0.0.1:6333").strip(),
        collection=os.getenv("QDRANT_COLLECTION", "knowledge_base").strip(),
        rag_top_k=int(os.getenv("RAG_TOP_K", "4")),
        # 重排相关度阈值：低于该值的片段不进入生成，用于减少「沾边但不相关」导致的硬答
        rag_min_score=float(os.getenv("RAG_MIN_SCORE", "0.3")),
        backend_base_url=os.getenv("BACKEND_BASE_URL", "http://127.0.0.1:8080").strip().rstrip("/"),
        internal_token=os.getenv("INTERNAL_TOKEN", "dev-internal-token-change-me").strip(),
        mock_llm=os.getenv("MOCK_LLM", "false").strip().lower() in ("1", "true", "yes"),
    )
