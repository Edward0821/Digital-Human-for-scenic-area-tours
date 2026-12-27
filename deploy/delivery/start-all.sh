#!/usr/bin/env bash
# ============================================================
# 交付包一键启动（第十五周卡 C-1）
# 前置：目标机装好 Docker Desktop；images/ 目录有 export-images.sh 的产物
#       （或目标机能访问 DaoCloud 镜像源——见 images-manifest.txt 拉取清单）
# 用法：cd deploy/delivery && bash start-all.sh
# 流程：load 镜像 → .env 检查 → 依次起四套 compose（kafka→主栈→search→flink）
#       → 提交 Flink 画像作业 → 建埋点 topic → 健康检查汇总
# 验收线：新同学照 README 30 分钟内全套起来
# ============================================================
set -euo pipefail

# Git Bash/MSYS 踩坑说明（部署实测 #7）：容器内路径用 //opt 双斜杠写法——
# 单斜杠 /opt/... 会被 Git Bash 改写成 Windows 路径致 docker exec 找不到文件；
# 而全局 MSYS_NO_PATHCONV=1 又会破坏 compose -f 的宿主机路径（/e/... → E:\e\...）。
# 双斜杠 //opt 在 MSYS 下不转换、Linux 容器内 //opt 等价 /opt，两边兼容。

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
DEPLOY_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
REPO_DIR="$(cd "$DEPLOY_DIR/.." && pwd)"
IMAGE_DIR="$SCRIPT_DIR/images"

step() { echo ""; echo "========== [$1] =========="; }
wait_for() {  # wait_for <描述> <重试次数> <curl 命令...>
  local desc="$1" tries="$2"; shift 2
  for i in $(seq 1 "$tries"); do
    if "$@" >/dev/null 2>&1; then echo "[OK] $desc"; return 0; fi
    echo "  ...等待 $desc（$i/$tries）"; sleep 5
  done
  echo "[FAIL] $desc 超时——按 README 常见坑排查"; return 1
}

step "1/7 加载交付镜像"
if ls "$IMAGE_DIR"/*.tar.gz >/dev/null 2>&1; then
  for f in "$IMAGE_DIR"/*.tar.gz; do
    echo "[load] $(basename "$f")"
    # 关键：cd 进镜像目录后用相对文件名——MSYS_NO_PATHCONV=1 时绝对 POSIX 路径(/e/...)
    # 会原样传给 gzip 报 "cannot find the path"，相对路径两边环境都兼容
    ( cd "$IMAGE_DIR" && docker load -i "$(basename "$f")" )
  done
else
  echo "[跳过] images/ 无 tar 包——假设目标机可拉取（按 images-manifest.txt 核对 docker images）"
fi

step "2/7 环境文件 .env"
if [ ! -f "$DEPLOY_DIR/.env" ]; then
  cp "$DEPLOY_DIR/.env.example" "$DEPLOY_DIR/.env"
  echo "[动作] 已生成 deploy/.env（含默认密码，正式环境请修改 MYSQL_ROOT_PASSWORD / MYSQL_APP_PASSWORD）"
else
  echo "[OK] deploy/.env 已存在"
fi

step "3/7 Kafka（埋点/问答消息队列，KRaft 单机）"
docker compose -f "$DEPLOY_DIR/docker-compose.kafka.yml" up -d
# KRaft 冷启动+旧卷恢复可能超 2 分钟（本机实测 3 分钟+），窗口放大到 5 分钟（60 次×5s）
wait_for "Kafka broker 可用" 60 docker exec scenic-kafka //opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server localhost:9092

step "4/7 主部署栈（scenic-mysql + scenic-redis + backend×2 + web）"
docker compose -f "$DEPLOY_DIR/docker-compose.yml" up -d
wait_for "MySQL 健康（初始化脚本自动执行 mysql/init/*.sql）" 60 \
  docker exec scenic-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"$(grep MYSQL_ROOT_PASSWORD "$DEPLOY_DIR/.env" | cut -d= -f2)" --silent
wait_for "Redis 可用" 12 docker exec scenic-redis redis-cli ping

step "5/7 Elasticsearch + Kibana（全文搜索）"
docker compose -f "$DEPLOY_DIR/docker-compose.search.yml" up -d
wait_for "ES 集群 green/yellow" 30 sh -c 'curl -s http://localhost:9200/_cluster/health | grep -q "\"status\":\"green\"\|\"status\":\"yellow\""'

step "6/7 Flink 集群 + 画像作业"
docker compose -f "$DEPLOY_DIR/docker-compose.flink.yml" up -d
wait_for "Flink JobManager Web UI" 24 curl -s http://localhost:8081/overview
# 埋点 topic（幂等创建，消息 key=sessionId 按 key 分区）
docker exec scenic-kafka //opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 \
  --create --if-not-exists --topic scenic-track --partitions 3 --replication-factor 1
# 提交画像作业（jar 由 compose 挂载在 /opt/job-jar；--redis-password "" 是踩坑清单 #3）
docker exec scenic-flink-jobmanager flink run -d -c com.scenic.flinkjob.TrackProfileJob \
  //opt/job-jar/flink-profile-job.jar \
  --bootstrap scenic-kafka:29092 --redis-host scenic-redis --redis-password "" \
  || echo "[提醒] 作业可能已提交过（flink run -d 幂等报错可忽略），Web UI http://localhost:8081 核对"

step "7/7 整体验证"
echo "-- 容器清单（期望 8 个 Up：kafka/mysql/redis/backend/backend2/web/es/kibana + flink×2）--"
docker ps --format "table {{.Names}}\t{{.Status}}"
echo "-- 后端健康（经 Nginx 负载均衡，多刷几次看 X-Upstream-Addr 在两实例间轮换）--"
for i in 1 2 3 4; do curl -s -o /dev/null -w "health #$i -> HTTP %{http_code}\n" http://localhost/api/v1/health || true; done
curl -s http://localhost/api/v1/health | head -c 200; echo
echo "-- ES 索引数据量 --"
COUNT=$(curl -s http://localhost:9200/scenic_spot/_count | grep -o '"value":[0-9]*' | cut -d: -f2)
if [ -z "$COUNT" ] || [ "$COUNT" -eq 0 ] 2>/dev/null; then
  echo "   索引为空（首次部署正常现象），自动执行全量同步..."
  CID=$(curl -s http://localhost/api/v1/auth/captcha | sed -n 's/.*"captchaId":"\([^"]*\)".*/\1/p')
  CODE=$(docker exec scenic-redis redis-cli GET "scenic:captcha:$CID" | tr -d '\r\n')
  TOKEN=$(curl -s -X POST http://localhost/api/v1/auth/login -H "Content-Type: application/json" \
    -d "{\"loginType\":\"password\",\"username\":\"admin\",\"password\":\"Admin#123456\",\"captchaId\":\"$CID\",\"captchaCode\":\"$CODE\"}" \
    | sed -n 's/.*"tokenValue":"\([^"]*\)".*/\1/p')
  if [ -n "$TOKEN" ]; then
    curl -s -X POST http://localhost/api/v1/admin/search/sync -H "Authorization: Bearer $TOKEN" | head -c 300; echo
    echo "   同步后索引量: $(curl -s http://localhost:9200/scenic_spot/_count)"
  else
    echo "   [提醒] 自动同步未成功（登录未通过），请手动执行 README 第 6 步"
  fi
else
  echo "   scenic_spot 现有 $COUNT 条，跳过同步"
fi

cat <<'EOF'

========== 全部完成 ==========
浏览器打开 http://localhost/ （admin / Admin#123456 + 图形验证码）
收尾三件事见 README："ES 全量同步 / 画像闭环验证 / 负载均衡演示"
EOF
