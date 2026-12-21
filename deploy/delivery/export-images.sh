#!/usr/bin/env bash
# ============================================================
# 一键镜像导出（第十五周卡 C-1）
# 用途：在装有 Docker Desktop 且已构建过全部镜像的机器上执行，
#       把交付所需镜像导出为 tar 包（交付包 images/ 目录）。
# 用法（Git Bash / WSL 均可）：
#   cd deploy/delivery && bash export-images.sh              # 只导自建镜像
#   cd deploy/delivery && THIRD_PARTY=1 bash export-images.sh # 连第三方镜像一起导（交付包体积大，推荐只带自建）
# 产物：./images/*.tar.gz（docker load 即可还原）
# ============================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
OUT_DIR="$SCRIPT_DIR/images"
mkdir -p "$OUT_DIR"

# ---- 自建镜像清单（必须由本机 build 出来；漏一个交付包就起不来） ----
SELF_IMAGES=(
  "digital-human-scenic-backend:latest"    # 后端（compose 构建，服务名 scenic-backend）
  "digital-human-scenic-backend2:latest"   # 后端第二实例（负载均衡，卡 C-2）
  "digital-human-scenic-web:latest"        # 前端 Nginx（静态 + 反代 + 负载均衡配置）
  "es-demo-es:8.15.0"                      # ES 自建镜像（带 IK 中文分词，课程演示环境构建——无公开等价物，必须导）
)

# ---- 第三方镜像清单（THIRD_PARTY=1 时导出；否则由 images-manifest.txt 记录 tag 按 README 拉取） ----
THIRD_IMAGES=(
  "docker.m.daocloud.io/library/mysql:8.0"
  "docker.m.daocloud.io/library/redis:8.0"
  "docker.m.daocloud.io/apache/kafka:3.7.0"
  "docker.m.daocloud.io/library/flink:1.20.0-java17"
  "docker.m.daocloud.io/kibana:8.15.0"
  "nginx:1.27"
)

save_image() {
  local img="$1"
  local fname
  fname=$(echo "$img" | sed 's|.*/||; s|[/:]|_|g').tar.gz
  if docker image inspect "$img" >/dev/null 2>&1; then
    echo "[save] $img -> $fname"
    docker save "$img" | gzip > "$OUT_DIR/$fname"
  else
    echo "[MISS] 本机不存在镜像 $img —— 先在项目根目录构建：docker compose -f deploy/docker-compose.yml build"
    exit 1
  fi
}

echo "== 导出目录：$OUT_DIR =="
for img in "${SELF_IMAGES[@]}"; do save_image "$img"; done

if [ "${THIRD_PARTY:-0}" = "1" ]; then
  echo "== 附带第三方镜像（交付包会大 ~3GB，仅目标机无法访问镜像源时才需要） =="
  for img in "${THIRD_IMAGES[@]}"; do save_image "$img"; done
else
  echo "== 第三方镜像不导出：按 images-manifest.txt 在目标机拉取（走 DaoCloud 源）=="
fi

echo "== 完成。校验：ls -lh $OUT_DIR =="
ls -lh "$OUT_DIR"
