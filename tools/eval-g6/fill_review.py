# -*- coding: utf-8 -*-
"""按双人评阅+仲裁结果回填评测 CSV（评阅人A/评阅人B/仲裁备注）。

用法：
    python fill_review.py --src <原始评测CSV> [--dst <输出CSV>]
--src 为组长下发的原始评测 CSV（utf-8-sig，含空白的评阅人A/B/仲裁备注列）；
省略 --dst 时就地回填 --src 文件。
"""
import argparse
import csv
from pathlib import Path

# 评阅人A（组长复核口径：原13道标记题中 4 partial转对 + #70转对，其余错题保持）
A_PARTIAL = {50, 51}
A_WRONG = {29, 83, 89, 91, 93, 95}
# 评阅人B（本机对真实管线回答独立判分）
B_PARTIAL = {21, 50, 51, 97}
B_WRONG = {28, 29, 83, 89, 91, 93, 95}
# 仲裁备注（分歧题 + 拒答类归因）
NOTES = {
    21: "分歧仲裁：A=对/B=partial → 终判对。语料01核心类型“弥勒佛坐像”已答准，“依崖凿就摩崖”为构造限定词，无事实错误",
    28: "分歧仲裁：A=对/B=错 → 终判错。语料查无凌云寺创建时间内容（03篇“唐代/1300多年”仅指乌尤寺），系统如实答没查到，归因=语料覆盖缺口，需补语料",
    97: "分歧仲裁：A=对/B=partial → 终判partial。语料04“有编号崖墓544座”，系统答“500多座”数字不精确",
    29: "拒答。语料查无“康熙六年重修”内容 → 补语料",
    83: "拒答。语料04有“东方佛都独立收费”内容 → 检索未召回，调top-k/复核分片",
    89: "拒答。语料仅有“概不退换”、缺“钱票当面点清” → 补语料",
    91: "拒答。语料05有“三属优待证”内容 → 检索未召回，调top-k/复核门票篇分片",
    93: "拒答。语料05有“伤残人民警察”内容 → 检索未召回，调top-k/复核门票篇分片",
    95: "拒答。语料04有“乐山大佛博物馆”内容 → 检索未召回，调top-k/复核分片",
    70: "本地替身预演曾误答STUB模板，真实管线回答正确（4路/201路）",
}

def grade(qid: int, partial: set, wrong: set) -> str:
    if qid in wrong:
        return "错"
    if qid in partial:
        return "partial"
    return "对"

parser = argparse.ArgumentParser(description="回填双人评阅与仲裁备注到评测结果 CSV")
parser.add_argument("--src", required=True, help="原始评测 CSV 路径（utf-8-sig）")
parser.add_argument("--dst", help="输出 CSV 路径；省略时就地覆盖 --src")
args = parser.parse_args()
src = Path(args.src)
dst = Path(args.dst) if args.dst else src

with src.open(encoding="utf-8-sig", newline="") as f:
    rows = list(csv.DictReader(f))
    fields = list(rows[0].keys())

assert len(rows) == 100, f"行数异常: {len(rows)}"

a_cnt = {"对": 0, "partial": 0, "错": 0}
b_cnt = {"对": 0, "partial": 0, "错": 0}
final_cnt = {"对": 0, "partial": 0, "错": 0}
for r in rows:
    qid = int(r["题号"])
    a = grade(qid, A_PARTIAL, A_WRONG)
    b = grade(qid, B_PARTIAL, B_WRONG)
    # 终稿：分歧按仲裁（#21→对、#97→partial、#28→错），无分歧取一致档
    final = a if a == b else {"21": "对", "97": "partial", "28": "错"}.get(str(qid), b)
    r["评阅人A"] = a
    r["评阅人B"] = b
    r["仲裁备注"] = NOTES.get(qid, "")
    a_cnt[a] += 1
    b_cnt[b] += 1
    final_cnt[final] += 1

with dst.open("w", encoding="utf-8-sig", newline="") as f:
    w = csv.DictWriter(f, fieldnames=fields)
    w.writeheader()
    w.writerows(rows)

print("A:", a_cnt, "准确率", a_cnt["对"], "%")
print("B:", b_cnt, "准确率", b_cnt["对"], "%")
print("终稿(仲裁后):", final_cnt, "准确率", final_cnt["对"], "%")
print("→", dst)
