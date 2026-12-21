# -*- coding: utf-8 -*-
"""G6 评测预演 · 步骤 3：生成双人评阅表模板。

从 questions.json 生成 双人评阅表-模板.csv：题号/分类/问题/标准答案/系统回答/出处预填，
评阅人A、评阅人B、仲裁列留空。两人独立判"对 / partial / 错"，
结果不一致的题按"出处"篇目回语料原文仲裁。

列序与在线飞书表一致：题号/分类/问题/标准答案/系统回答/出处/
评阅人A/评阅人B/是否一致/仲裁结论/仲裁备注。
"是否一致"与表尾统计块由在线表公式维护，CSV 中留空。

用法：python tools/eval-g6/build_review_sheet.py
"""
import csv
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
QUESTIONS = HERE / "questions.json"
OUT = HERE / "双人评阅表-模板.csv"

COLUMNS = ["题号", "分类", "问题", "标准答案", "系统回答", "出处",
           "评阅人A(对/partial/错)", "评阅人B(对/partial/错)",
           "是否一致", "仲裁结论", "仲裁备注"]


def main() -> None:
    items = json.loads(QUESTIONS.read_text(encoding="utf-8"))
    with OUT.open("w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=COLUMNS)
        w.writeheader()
        for it in items:
            w.writerow({
                "题号": it["id"],
                "分类": it["category"],
                "问题": it["question"],
                "标准答案": it["standard_answer"],
                "系统回答": "",
                "出处": it["source"],
                "评阅人A(对/partial/错)": "",
                "评阅人B(对/partial/错)": "",
                "是否一致": "",
                "仲裁结论": "",
                "仲裁备注": "",
            })
    print(f"已生成 {OUT.name}（{len(items)} 题）")


if __name__ == "__main__":
    main()
