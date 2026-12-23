"""文档切片：按段落切，每片约 500 字、相邻重叠 50 字（保留跨段上下文）。"""

CHUNK_SIZE = 500
OVERLAP = 50


def chunk_text(text: str, size: int = CHUNK_SIZE, overlap: int = OVERLAP) -> list[str]:
    text = (text or "").replace("\r\n", "\n").strip()
    if not text:
        return []
    paragraphs = [p.strip() for p in text.split("\n") if p.strip()]
    chunks: list[str] = []
    current = ""
    for para in paragraphs:
        # 单段超长时按长度硬切
        while len(para) > size:
            if current:
                chunks.append(current)
                current = ""
            chunks.append(para[:size])
            para = para[size - overlap:]
        if len(current) + len(para) + 1 <= size:
            current = f"{current}\n{para}".strip()
        else:
            if current:
                chunks.append(current)
                # 下一片带上上一片末尾 overlap 字，避免跨片语义断裂
                current = (current[-overlap:] + "\n" + para).strip()
            else:
                current = para
    if current:
        chunks.append(current)
    return chunks
