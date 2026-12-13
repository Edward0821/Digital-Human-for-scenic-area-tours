# -*- coding: utf-8 -*-
"""G6 评测预演 · 步骤 2：100 题自动评测脚本（零第三方依赖，仅用标准库）。

逐题把 questions.json 的问题发给问答接口 POST /api/v1/qa，记录系统回答与延迟，
增量写出 评测结果.csv（题号/问题/标准答案/系统回答，评阅列留空）。

接口契约（QaController）：
    请求体 { sessionId, question, interactionType: "TEXT" }
    响应 Result { code:0, message, data:{ answer, answerType, latencyMs, cached } }
    code=0 成功；1xxxx 参数错（不重试，直接记失败）；5xxxx 系统错/网络错（重试 2 次）。

设计口径：
- 限速：每题间隔 --interval 秒（默认 3s），DeepSeek 额度有限，不并发；
- 断点续跑：已写过"系统回答"的题号自动跳过，Ctrl+C 后重跑接着来；
- 单会话：全程一个 sessionId，贴近游客一次会话连续提问；
- 不自动判分：准确率由双人评阅后统计，脚本只负责把回答原样落盘。

用法：
    python tools/eval-g6/run_eval.py                      # 全量 100 题
    python tools/eval-g6/run_eval.py --limit 3           # 试跑 3 题（先验证管线与额度）
    python tools/eval-g6/run_eval.py --base http://192.168.1.10:8080 --interval 5
    python tools/eval-g6/run_eval.py --out 评测结果-第二轮.csv
"""
import argparse
import csv
import json
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

# Windows 控制台默认 GBK，打印中文/延迟不报错
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

HERE = Path(__file__).resolve().parent
QUESTIONS = HERE / "questions.json"
DEFAULT_OUT = HERE / "评测结果.csv"

COLUMNS = [
    "题号", "分类", "问题", "标准答案", "系统回答",
    "耗时ms", "是否缓存", "状态", "错误信息",
    "评阅人A", "评阅人B", "仲裁备注",
]

RETRYABLE = 2          # 5xxxx/网络错误重试次数
TIMEOUT = 60           # 单题超时（DeepSeek 生成可能较慢）


def retryable(err: str) -> bool:
    """仅 5xxxx 系统错、HTTP 5xx、网络/超时/非JSON 才重试；1xxxx 参数错、HTTP 4xx 不重试。"""
    if err.startswith(("网络错误", "响应非 JSON")):
        return True
    if err.startswith("HTTP "):
        code = err.split()[1]
        return code.startswith("5")
    if err.startswith("业务码 "):
        return err.split()[1].startswith("5")
    return False


def ask(base: str, session_id: str, question: str) -> tuple[dict, int, str]:
    """发一题，返回 (data, latency_ms, error)。成功时 error 为空。"""
    body = json.dumps({
        "sessionId": session_id,
        "question": question,
        "interactionType": "TEXT",
    }).encode("utf-8")
    req = urllib.request.Request(
        f"{base.rstrip('/')}/api/v1/qa",
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        latency = int((time.time() - start) * 1000)
        try:
            payload = json.loads(e.read().decode("utf-8"))
        except Exception:
            payload = {}
        code = payload.get("code", e.code)
        return {}, latency, f"HTTP {e.code} code={code} {payload.get('message', '')}"
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        latency = int((time.time() - start) * 1000)
        return {}, latency, f"网络错误: {e}"
    except json.JSONDecodeError as e:
        latency = int((time.time() - start) * 1000)
        return {}, latency, f"响应非 JSON: {e}"

    latency = int((time.time() - start) * 1000)
    code = payload.get("code")
    if code == 0:
        return payload.get("data") or {}, latency, ""
    return {}, latency, f"业务码 {code}: {payload.get('message', '')}"


def already_done(path: Path) -> set[int]:
    """断点续跑：已有系统回答的题号跳过。"""
    done: set[int] = set()
    if not path.exists():
        return done
    with path.open(encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            if row.get("系统回答", "").strip():
                done.add(int(row["题号"]))
    return done


def main() -> int:
    ap = argparse.ArgumentParser(description="G6 100 题自动评测")
    ap.add_argument("--base", default="http://localhost:8080", help="后端地址，默认 http://localhost:8080")
    ap.add_argument("--interval", type=float, default=3.0, help="每题间隔秒数，默认 3（保护 DeepSeek 额度）")
    ap.add_argument("--limit", type=int, default=0, help="只跑前 N 题，0=全量")
    ap.add_argument("--out", default=str(DEFAULT_OUT), help="输出 CSV 路径")
    args = ap.parse_args()

    questions = json.loads(QUESTIONS.read_text(encoding="utf-8"))
    if args.limit > 0:
        questions = questions[: args.limit]

    out_path = Path(args.out)
    done = already_done(out_path)
    new_file = not out_path.exists()
    f = out_path.open("a", encoding="utf-8-sig", newline="")
    writer = csv.DictWriter(f, fieldnames=COLUMNS)
    if new_file:
        writer.writeheader()

    session_id = f"g6-eval-{uuid.uuid4().hex[:8]}"
    print(f"sessionId={session_id}  目标 {len(questions)} 题，已完成 {len(done)} 题，间隔 {args.interval}s")

    ok = fail = 0
    latencies: list[int] = []
    failed_ids: list[int] = []

    for i, q in enumerate(questions):
        qid = q["id"]
        if qid in done:
            continue

        data, latency, err = ask(args.base, session_id, q["question"])
        if err and retryable(err):
            # 5xxxx/网络错按 RETRYABLE 重试；1xxxx 参数错、HTTP 4xx 直接记失败
            for _ in range(RETRYABLE):
                time.sleep(2)
                data, latency, err = ask(args.base, session_id, q["question"])
                if not err:
                    break

        if err:
            fail += 1
            failed_ids.append(qid)
            row = {
                "题号": qid, "分类": q["category"], "问题": q["question"],
                "标准答案": q["standard_answer"], "系统回答": "",
                "耗时ms": latency, "是否缓存": "", "状态": "失败", "错误信息": err,
                "评阅人A": "", "评阅人B": "", "仲裁备注": "",
            }
            print(f"[{i + 1}/{len(questions)}] #{qid} 失败: {err}")
        else:
            ok += 1
            latencies.append(latency)
            row = {
                "题号": qid, "分类": q["category"], "问题": q["question"],
                "标准答案": q["standard_answer"], "系统回答": data.get("answer", ""),
                "耗时ms": data.get("latencyMs", latency),
                "是否缓存": "是" if data.get("cached") else "否",
                "状态": "成功", "错误信息": "",
                "评阅人A": "", "评阅人B": "", "仲裁备注": "",
            }
            print(f"[{i + 1}/{len(questions)}] #{qid} 成功 {data.get('latencyMs', latency)}ms")

        writer.writerow(row)
        f.flush()
        time.sleep(args.interval)

    f.close()
    avg = round(sum(latencies) / len(latencies), 1) if latencies else 0
    print(f"\n完成：成功 {ok}，失败 {fail}，平均延迟 {avg}ms → {out_path.name}")
    if failed_ids:
        print(f"失败题号：{failed_ids}（重跑本脚本即自动续跑，已成功题不重复发）")
    print("下一步：两人独立填 评阅人A/B（对/partial/错），分歧题按出处篇目仲裁。")
    return 0 if fail == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
