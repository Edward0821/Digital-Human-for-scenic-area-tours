# -*- coding: utf-8 -*-
"""本地 RediSearch 替身（6380）：无需 Docker/Redis Stack，供 G6 评测本机跑通 RAG。

只实现 RedisVectorStore 用到的命令：
  PING / SELECT / AUTH / FT.CREATE / FT.DROPINDEX / FT.INFO / HSET / FT.SEARCH(KNN)
启动时自带嵌入 chunks.json（硅基流动 Qwen3-Embedding-0.6B），内存里做余弦 KNN，
FT.SEARCH 返回 parseSearchReply 期望的 [total, id, [f,v...], ...] 平铺格式。

用法：
  python redislite_shim.py --key sk-xxx --chunks <chunks.json路径> --port 6380
"""
import argparse
import json
import math
import socket
import struct
import sys
import threading
import urllib.request
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

# ---------- 嵌入 ----------

def embed_batch(texts, key, base="https://api.siliconflow.cn/v1",
                model="Qwen/Qwen3-Embedding-0.6B"):
    body = json.dumps({"model": model, "input": texts}).encode("utf-8")
    req = urllib.request.Request(
        f"{base}/embeddings", data=body, method="POST",
        headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as r:
        payload = json.loads(r.read().decode("utf-8"))
    arr = sorted(payload["data"], key=lambda d: d["index"])
    return [item["embedding"] for item in arr]


# ---------- 内存语料 ----------

class Corpus:
    def __init__(self):
        self.items = []  # {id,text,file,source,vec}
        self.lock = threading.Lock()

    def load(self, chunks_path: Path, key: str):
        chunks = json.loads(chunks_path.read_text(encoding="utf-8"))
        texts = [c["text"] for c in chunks]
        vecs = []
        for s in range(0, len(chunks), 16):
            batch = texts[s:s + 16]
            vecs.extend(embed_batch(batch, key))
            print(f"[shim] 嵌入 {len(vecs)}/{len(chunks)}", flush=True)
        for c, v in zip(chunks, vecs):
            self.items.append({
                "id": c["id"], "text": c["text"], "file": c["file"],
                "source": c.get("source", ""), "vec": v,
            })
        print(f"[shim] 语料装载完成 {len(self.items)} 片", flush=True)

    @staticmethod
    def _norm(v):
        n = math.sqrt(sum(x * x for x in v)) or 1.0
        return [x / n for x in v]

    def knn(self, qvec, k):
        q = self._norm(qvec)
        out = []
        with self.lock:
            for it in self.items:
                u = self._norm(it["vec"])
                sim = sum(a * b for a, b in zip(q, u))
                sim = max(-1.0, min(1.0, sim))
                distance = 1.0 - sim
                out.append((distance, it))
        out.sort(key=lambda x: x[0])
        return out[:k]


# ---------- RESP ----------

def rb(data: bytes):
    return b"$" + str(len(data)).encode() + b"\r\n" + data + b"\r\n"

def rs(text: str):
    return b"+" + text.encode() + b"\r\n"

def ri(n: int):
    return b":" + str(n).encode() + b"\r\n"

def rarr(parts: list):
    return b"*" + str(len(parts)).encode() + b"\r\n" + b"".join(parts)

def parse_client(buf: bytes):
    """解析一条 RESP 命令，返回 (args[list[bytes]], 剩余buf)。支持数组/批量/简单行。"""
    if not buf:
        return None, buf
    # 首行 *N 数组
    if buf[0:1] == b"*":
        nl = buf.index(b"\r\n")
        n = int(buf[1:nl])
        pos = nl + 2
        args = []
        for _ in range(n):
            if buf[pos:pos + 1] != b"$":
                return None, buf
            eol = buf.index(b"\r\n", pos)
            ln = int(buf[pos + 1:eol])
            pos = eol + 2
            args.append(buf[pos:pos + ln])
            pos += ln + 2
        return args, buf[pos:]
    # 内联命令（少见）
    parts = buf.split()
    return parts, b""


# ---------- 连接处理 ----------

def handle(conn: socket.socket, corpus: Corpus):
    buf = b""
    try:
        while True:
            chunk = conn.recv(8192)
            if not chunk:
                break
            buf += chunk
            while True:
                try:
                    args, rest = parse_client(buf)
                except (ValueError, IndexError):
                    args = None
                    rest = b""
                if args is None:
                    break
                buf = rest
                cmd = args[0].decode().upper() if args else ""
                reply = dispatch(cmd, args, corpus)
                conn.sendall(reply)
    except (ConnectionResetError, BrokenPipeError):
        pass
    finally:
        conn.close()


def dispatch(cmd: str, args: list, corpus: Corpus) -> bytes:
    if cmd == "PING":
        return rs("PONG")
    if cmd in ("SELECT", "AUTH", "CLIENT", "CONFIG", "HELLO"):
        return rs("OK")
    if cmd == "FT.CREATE":
        return rs("OK")
    if cmd == "FT.DROPINDEX":
        return rs("OK")
    if cmd == "FT.INFO":
        return rarr([rb(b"num_docs"), rb(str(len(corpus.items)).encode())])
    if cmd == "HSET":
        return ri(1)
    if cmd in ("SET", "GET", "EXPIRE", "INCR", "DEL", "EXISTS", "TYPE", "KEYS", "SCAN"):
        # 备用命令兜底，避免未知命令炸连接
        if cmd == "GET":
            return rb(b"")
        if cmd == "INCR":
            return ri(1)
        return rs("OK")
    if cmd == "FT.SEARCH":
        return ft_search(args, corpus)
    return rs("OK")


def ft_search(args: list, corpus: Corpus) -> bytes:
    # args: FT.SEARCH index query PARAMS 2 vec <blob> SORTBY ... RETURN ... DIALECT 2
    vec = None
    for i, a in enumerate(args):
        if a == b"PARAMS" and i + 3 < len(args) and args[i + 2] == b"vec":
            vec = args[i + 3]
            break
    if vec is None or len(vec) % 4 != 0:
        return rarr([ri(0)])
    qvec = struct.unpack(f"<{len(vec)//4}f", vec)
    k = 4
    for i, a in enumerate(args):
        if a == b"KNN" and i + 1 < len(args):
            try:
                k = int(args[i + 1])
            except ValueError:
                pass
    hits = corpus.knn(list(qvec), k)
    parts = [ri(len(hits))]
    for distance, it in hits:
        doc = rarr([
            rb(b"text"), rb(it["text"].encode("utf-8")),
            rb(b"file"), rb(it["file"].encode("utf-8")),
            rb(b"source"), rb(it["source"].encode("utf-8")),
            rb(b"score"), rb(f"{distance:.6f}".encode()),
        ])
        parts.append(rb(it["id"].encode("utf-8")))
        parts.append(doc)
    return rarr(parts)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--key", required=True)
    ap.add_argument("--chunks", required=True)
    ap.add_argument("--port", type=int, default=6380)
    ap.add_argument("--host", default="127.0.0.1")
    args = ap.parse_args()

    corpus = Corpus()
    corpus.load(Path(args.chunks), args.key)

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((args.host, args.port))
    srv.listen(32)
    print(f"[shim] RediSearch 替身监听 {args.host}:{args.port}", flush=True)
    while True:
        conn, _ = srv.accept()
        threading.Thread(target=handle, args=(conn, corpus), daemon=True).start()


if __name__ == "__main__":
    sys.exit(main())
