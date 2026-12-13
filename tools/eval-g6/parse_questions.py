# -*- coding: utf-8 -*-
"""G6 评测预演 · 步骤 1：测试题 md → 结构化 JSON。

解析 docs/语料/乐山大佛/测试题-初稿.md（100 题，问题+标准答案+出处三件套），
输出 questions.json：
    [{"id", "category", "question", "standard_answer", "source"}, ...]

规则：
- `## 一、历史沿革类（20题）` → category 取括号前的类名
- `N. 问题` 行起题，随后缩进的 `答案：` / `出处：` 归到本题
- 答案跨行时并入本题（本稿均为单行，此处只做兜底）
- 解析后硬校验：题号 1..100 连续、四类题数 20/20/35/25、字段无空；
  任一不满足直接非零退出，防止评测集悄悄缺题。

用法：python tools/eval-g6/parse_questions.py
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "语料" / "乐山大佛" / "测试题-初稿.md"
OUT = Path(__file__).resolve().parent / "questions.json"

SECTION_RE = re.compile(r"^##\s+[一二三四五六七八九十]+、(.+?)（\d+题）")
QUESTION_RE = re.compile(r"^\s*(\d+)\.\s+(.+?)\s*$")
ANSWER_RE = re.compile(r"^\s*答案：(.+?)\s*$")
SOURCE_RE = re.compile(r"^\s*出处：(.+?)\s*$")

# 题量硬指标（与 md 末尾"出题覆盖统计"表一致）
EXPECTED = {"历史沿革类": 20, "文化特色类": 20, "景点实用信息类": 35, "常见FAQ类": 25}


def parse() -> list[dict]:
    category = None
    items: list[dict] = []
    cur: dict | None = None

    for raw in SRC.read_text(encoding="utf-8").splitlines():
        sec = SECTION_RE.match(raw)
        if sec:
            category = sec.group(1).strip()
            continue

        # 题区之后的附录（## 出题覆盖统计 / ## 备注 / 表格行）不再并入答案
        if raw.lstrip().startswith("##"):
            if cur:
                items.append(cur)
                cur = None
            continue

        q = QUESTION_RE.match(raw)
        if q and not raw.lstrip().startswith(("答案", "出处")):
            if cur:
                items.append(cur)
            cur = {
                "id": int(q.group(1)),
                "category": category,
                "question": q.group(2).strip(),
                "standard_answer": "",
                "source": "",
            }
            continue

        if cur is None:
            continue
        ans = ANSWER_RE.match(raw)
        if ans:
            cur["standard_answer"] = (cur["standard_answer"] + ans.group(1)).strip()
            continue
        src = SOURCE_RE.match(raw)
        if src:
            cur["source"] = src.group(1).strip()
            continue
        # 兜底：答案/出处之间的续行并入标准答案；跳过表格行与附录条目
        if raw.strip() and not raw.lstrip().startswith(("#", "|", "-")):
            cur["standard_answer"] += raw.strip()

    if cur:
        items.append(cur)
    return items


def validate(items: list[dict]) -> list[str]:
    errors: list[str] = []
    ids = [it["id"] for it in items]
    if ids != list(range(1, 101)):
        missing = sorted(set(range(1, 101)) - set(ids))
        errors.append(f"题号不连续：缺 {missing[:10]}{'…' if len(missing) > 10 else ''}，共 {len(missing)} 题")

    counts: dict[str, int] = {}
    for it in items:
        counts[it["category"]] = counts.get(it["category"], 0) + 1
        for field in ("question", "standard_answer", "source"):
            if not str(it.get(field, "")).strip():
                errors.append(f"第 {it['id']} 题缺 {field}")

    for cat, n in EXPECTED.items():
        if counts.get(cat, 0) != n:
            errors.append(f"分类 {cat} 题数 {counts.get(cat, 0)} ≠ 预期 {n}")
    return errors


def main() -> int:
    items = parse()
    errors = validate(items)
    if errors:
        print("解析校验失败：", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1

    OUT.write_text(json.dumps(items, ensure_ascii=False, indent=2), encoding="utf-8")
    counts: dict[str, int] = {}
    for it in items:
        counts[it["category"]] = counts.get(it["category"], 0) + 1
    print(f"解析成功：共 {len(items)} 题 → {OUT.name}")
    for cat, n in counts.items():
        print(f"  {cat}: {n}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
