#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
追加B 演示数据预热脚本：走真实 QA-1/QA-2 链路灌评价数据（不改库、不造假数据）。

做什么：
  1) 逐题 POST /api/v1/qa —— 真实提问（RAG 管线；本地 app.kafka.enabled=false 时同步落库 qa_record）
  2) GET  /api/v1/qa/records?sessionId=... —— QA-3 找到刚落的记录（Kafka 开启时自动轮询等落库）
  3) POST /api/v1/qa/records/{id}/feedback —— QA-2 真实评价（服务端归属校验 + 防重复）

为什么不算造假：全部数据是系统真实产生的问答 + 真实评价落库，报告页数字与 QA-2 实测天然一致，
只是"演示前把游客行为预热出来"。趋势图只有"今天"一根柱是数据的真实形态（API 无法回填历史日期），
想看多日形态就分多天跑。

用法（后端已启动即可，前端无需启动）：
  python tools\\report-demo\\seed_feedback.py --base http://localhost:8080 --total 24 --bad-every 4
跑完：登录 ADMIN -> 数据大屏 -> 满意度报告 -> 立即刷新。
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import urlencode

BASE = "http://localhost:8080"
API = "/api/v1"

# 兜底题库：G6 题库 JSON 缺失时使用（正常路径读 tools/eval-g6/questions.json 复用评测题库）
FALLBACK_QUESTIONS = [
    "乐山大佛是哪一年开始开凿的？",
    "乐山大佛有多高？",
    "乐山大佛是什么类型的造像？",
    "凌云寺创建于什么时期？",
    "乌尤寺有什么历史？",
    "麻浩崖墓是什么？",
    "灵宝塔有多高？",
    "去乐山大佛怎么走？",
    "景区门票多少钱？",
    "乐山大佛和弥勒佛有什么关系？",
    "大佛景区的开放时间是几点？",
    "游船观佛需要注意什么？",
]


def http_json(method, path, body=None, params=None, timeout=30):
    """最小 HTTP 封装（urllib 零依赖，与 run_eval.py 同款思路）；业务码非 0 抛错"""
    url = BASE + API + path
    if params:
        url += "?" + urlencode(params)
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raise RuntimeError(f"{method} {path} -> HTTP {e.code}: {e.read().decode('utf-8', 'replace')[:120]}")
    if isinstance(payload, dict) and payload.get("code") not in (0, None):
        raise RuntimeError(f"{method} {path} -> 业务码 {payload.get('code')}: {payload.get('message')}")
    return payload.get("data") if isinstance(payload, dict) else payload


def load_questions():
    """优先复用 G6 评测题库（tools/eval-g6/questions.json），缺失则用内置兜底题"""
    here = os.path.dirname(os.path.abspath(__file__))
    bank = os.path.join(here, "..", "eval-g6", "questions.json")
    try:
        with open(bank, encoding="utf-8") as f:
            return [q["question"] for q in json.load(f)]
    except Exception:
        return FALLBACK_QUESTIONS


def fetch_records(session_id):
    """QA-3 会话历史（第 1 页 100 条）：拿 recordId 和评价状态"""
    data = http_json("GET", "/qa/records", params={"sessionId": session_id, "page": 1, "size": 100})
    return data.get("list") or []


def main():
    ap = argparse.ArgumentParser(description="追加B满意度报告页·演示数据预热（真实QA-1/QA-2链路）")
    ap.add_argument("--base", default="http://localhost:8080", help="后端地址，默认 http://localhost:8080")
    ap.add_argument("--session", default=None, help="会话ID，默认 seed-report-<时间戳>（QA-2 归属校验靠它）")
    ap.add_argument("--total", type=int, default=24, help="预热问答条数，默认 24")
    ap.add_argument("--bad-every", type=int, default=4, help="每 N 条打 1 条差评，默认 4（约 25%% 差评率）")
    ap.add_argument("--interval", type=float, default=1.0, help="每题间隔秒，默认 1.0")
    args = ap.parse_args()

    global BASE
    BASE = args.base.rstrip("/")
    session_id = args.session or time.strftime("seed-report-%Y%m%d-%H%M%S")
    questions = load_questions()
    if args.total > len(questions):
        print(f"题库只有 {len(questions)} 题，--total 自动降到 {len(questions)}")
        args.total = len(questions)

    print(f"sessionId={session_id}  目标 {args.total} 题（每 {max(1, args.bad_every)} 条 1 条差评），间隔 {args.interval}s")
    print(f"后端 {BASE} ｜ 提问走 QA-1（真实 RAG 管线），评价走 QA-2（真实归属校验）")

    done_good = done_bad = fail = 0
    fed_ids = set()
    for i in range(args.total):
        q = questions[i]
        verdict = "BAD" if (i + 1) % max(1, args.bad_every) == 0 else "GOOD"
        try:
            # 1) 真实提问
            http_json("POST", "/qa", body={"sessionId": session_id, "question": q, "interactionType": "TEXT"})
            # 2) 找到刚落的记录（Kafka 异步落库时最多等 10s）
            rec = None
            for _ in range(20):
                for r in fetch_records(session_id):
                    if r.get("id") and r.get("question") == q and not r.get("satisfaction") and r["id"] not in fed_ids:
                        rec = r
                        break
                if rec:
                    break
                time.sleep(0.5)
            if not rec:
                raise RuntimeError("未找到落库记录（Kafka 未消费或接口异常）")
            # 3) 真实评价（重复评价会 409/20007；fed_ids 防自己打重）
            http_json("POST", f"/qa/records/{rec['id']}/feedback", body={"satisfaction": verdict},
                      params={"sessionId": session_id})
            fed_ids.add(rec["id"])
            if verdict == "GOOD":
                done_good += 1
            else:
                done_bad += 1
            print(f"#{i + 1:<3} {verdict}  {q}")
        except Exception as e:
            fail += 1
            print(f"#{i + 1:<3} 失败  {q}  ->  {e}")
        time.sleep(args.interval)

    # 终校验：重拉会话记录，核对评价数与报告页口径一致
    rows = fetch_records(session_id)
    rated = [r for r in rows if r.get("satisfaction")]
    print("-" * 56)
    print(f"完成：好评 {done_good}，差评 {done_bad}，失败 {fail}；会话内已评价 {len(rated)}/{len(rows)} 条")
    print("下一步：登录 ADMIN -> 数据大屏 -> 满意度报告 -> 立即刷新（RPT-5 未上线时为近 7 天降级口径）")


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    main()
