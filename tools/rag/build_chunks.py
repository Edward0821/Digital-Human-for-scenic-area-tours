# -*- coding: utf-8 -*-
"""G3 RAG 管线 · 步骤 1：语料分片。

把 docs/语料/乐山大佛/*.md 切成 300~500 字/片的语义块，输出 chunks.json：
    [{"id", "file", "heading", "text", "source"}, ...]

切分规则（台账口径）：
- 按标题切优先：# 大标题 / ## 小节 边界即分片边界
- 片内超 500 字按句子边界（。！？）累加再切，避免句子被拦腰截断
- 相邻小碎片（<120 字）在同一个小节内合并，凑到目标区间
- <!-- 来源 --> HTML 注释剥离出正文，source 记进元数据（评阅仲裁时能回溯出处）
- 测试题-初稿.md 不入库（那是 G6 评测集，混进语料会造成"考试泄题"）

用法：python tools/rag/build_chunks.py
"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "docs" / "语料" / "乐山大佛"
OUT = Path(__file__).resolve().parent / "chunks.json"

TARGET_MIN, TARGET_MAX = 300, 500
MERGE_MIN = 120          # 低于此长度的小碎片尝试与同节前片合并
EXCLUDE = {"测试题-初稿.md"}   # G6 评测集不入库
SENT_SPLIT = re.compile(r"(?<=[。！？!?])")


def strip_comments(text: str):
    """剥 <!-- ... --> 注释；来源注释抽出来进 source 字段。"""
    sources = re.findall(r"<!--\s*(来源：.*?)\s*-->", text, flags=re.S)
    body = re.sub(r"<!--.*?-->", "", text, flags=re.S)
    return body.strip(), "；".join(s.strip() for s in sources)


def split_long(text: str):
    """超 500 字的块按句子边界累加切分。"""
    sentences = [s for s in SENT_SPLIT.split(text) if s.strip()]
    pieces, buf = [], ""
    for s in sentences:
        if buf and len(buf) + len(s) > TARGET_MAX:
            pieces.append(buf)
            buf = s
        else:
            buf += s
    if buf.strip():
        pieces.append(buf)
    return pieces


def chunk_section(fname: str, h1: str, h2: str, body: str, source: str):
    """一个小节 → 若干分片。段落与 bullet 清单先归组，再按长度合并/切分。"""
    paras = [p.strip() for p in re.split(r"\n\s*\n", body) if p.strip()]
    label = f"{h1} · {h2}" if h2 and h2 != h1 else h1

    raw = []
    for p in paras:
        if p.startswith(("- ", "* ")) and len(p) > TARGET_MAX:
            # 超长 bullet 清单：按条目累积分组（每片尽量 300~500 字，条目本身不拆）
            group, buf = [], ""
            for item in p.splitlines():
                if buf and len(buf) + len(item) + 1 > TARGET_MAX:
                    group.append(buf)
                    buf = item
                else:
                    buf = (buf + "\n" + item) if buf else item
            if buf.strip():
                group.append(buf)
            raw.extend(group)
        else:
            raw.append(p)

    # 长段落先按句子切
    pieces = []
    for p in raw:
        if len(p) > TARGET_MAX:
            pieces.extend(split_long(p))
        else:
            pieces.append(p)

    # 碎片合并：同节内向相邻前片凑，直到进入目标区间
    merged = []
    for p in pieces:
        if merged and len(merged[-1]) < MERGE_MIN and len(merged[-1]) + len(p) <= TARGET_MAX:
            merged[-1] += "\n" + p
        else:
            merged.append(p)

    chunks = []
    for text in merged:
        if len(text.strip()) < 20:      # 纯标题/空壳丢弃
            continue
        chunks.append(text.strip())
    return chunks


def parse_file(path: Path):
    fname = path.name
    text, source = strip_comments(path.read_text(encoding="utf-8"))
    lines = text.splitlines()

    results = []
    h1, h2, buf = None, None, []

    def emit():
        nonlocal buf
        if h2 is not None and buf:
            body = "\n".join(buf).strip()
            if body:
                for c in chunk_section(fname, h1, h2, body, source):
                    results.append(c)
        buf = []

    for line in lines:
        if line.startswith("# ") and not line.startswith("## "):
            h1 = line[2:].strip()
        elif line.startswith("## "):
            emit()
            h2 = line[3:].strip()
        elif h2 is not None:
            buf.append(line)
    emit()
    return results


def main():
    files = sorted(p for p in CORPUS.glob("*.md") if p.name not in EXCLUDE)
    chunks = []
    for path in files:
        texts = parse_file(path)
        for i, t in enumerate(texts):
            # 取首行小标题辅助定位（正文里没有标题时 heading 就是文件大标题）
            chunks.append({
                "id": f"{path.stem}-{i:02d}",
                "file": path.name,
                "heading": path.stem.split("-", 1)[-1],
                "text": t,
                "source": "",
            })
        # 回填 source（同一文件的分片共享出处）
        _, src = strip_comments(path.read_text(encoding="utf-8"))
        for c in chunks:
            if c["file"] == path.name:
                c["source"] = src

    OUT.write_text(json.dumps(chunks, ensure_ascii=False, indent=1), encoding="utf-8")

    lens = [len(c["text"]) for c in chunks]
    print(f"文件数：{len(files)}（排除：{'、'.join(sorted(EXCLUDE))}）")
    print(f"分片数：{len(chunks)}  →  {OUT}")
    print(f"片长 min/avg/max = {min(lens)}/{sum(lens)//len(lens)}/{max(lens)}")
    bad = [c["id"] for c in chunks if len(c["text"]) > TARGET_MAX + 60]
    print(f"超长片（>{TARGET_MAX + 60} 字）：{len(bad)} 片 {bad[:5]}")


if __name__ == "__main__":
    main()
