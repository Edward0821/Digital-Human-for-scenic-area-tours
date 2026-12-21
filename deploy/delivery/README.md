# 交付包一键启动 README（第十五周卡 C-1）

> 目标：**新同学在干净环境 30 分钟起全套**（安装部署文档 v0.9 验收线的落地版）。
> 交付物 = 自建镜像 tar（export-images.sh 产物）+ 本目录脚本 + 仓库本身。
> 适用：Docker Desktop for Windows / macOS / Linux。
> Windows 一键脚本二选一：`start-all.sh`（需 Git Bash）或 `start-all.ps1`（纯净 Windows，
> 右键"使用 PowerShell 运行"，或 `powershell -ExecutionPolicy Bypass -File start-all.ps1`）。

## 交付包内容清单

| 文件 | 说明 |
|---|---|
| `images/*.tar.gz` | 自建镜像 4 个：backend / backend2 / web / es-demo-es(带 IK)。由 `export-images.sh` 在构建机导出 |
| `export-images.sh` | 在**构建机**执行：docker save 导出镜像（THIRD_PARTY=1 可连第三方一起导） |
| `start-all.sh` | 在**目标机**执行：load 镜像 → 四套 compose 按序起 → topic/健康检查一条龙 |
| `images-manifest.txt` | 第三方镜像 tag 清单（目标机走 DaoCloud 源拉取，或离线包随带） |
| 仓库 `deploy/` 四套 compose + `mysql/init/*.sql` | 初始化随 scenic-mysql 容器首启自动执行 |

## 30 分钟流程（照做即可）

**第 1 步（构建机，5 分钟）**：导出镜像
```bash
cd 数字人项目根目录
docker compose -f deploy/docker-compose.yml build   # 产出 backend/backend2/web 镜像
cd deploy/delivery && bash export-images.sh         # 导出自建镜像 tar（含 es-demo-es）
```
> es-demo-es:8.15.0（ES+IK 自建镜像）无公开等价物，**必须**随包走；构建来源见 docker-compose.search.yml 头注释。

**第 2 步（目标机，2 分钟）**：打包拷贝
```bash
# 拷贝整个仓库（或至少 deploy/ + mysql/ + flink-job/target/*.jar）+ delivery/images/ 到目标机
```
> flink-job/target/flink-profile-job.jar 需先在构建机 `cd flink-job && mvn -q package -DskipTests` 打出（compose 已挂载该目录给 JobManager）。

**第 3 步（目标机，8 分钟）**：一键启动
```bash
cd deploy/delivery && bash start-all.sh
```
脚本自动完成：load 镜像 → 生成 .env → Kafka → 主栈（MySQL 初始化脚本自动执行 18+ 张表 + 24 条景点）→ ES → Flink + 画像作业 + 埋点 topic → 健康检查汇总。

**第 4 步（3 分钟）**：浏览器验证
- 打开 `http://localhost/` → 首页应见乐山大佛真实景点卡片
- 登录 `admin / Admin#123456`（+ 图形验证码）

**第 5 步（5 分钟）**：ES 全量同步（首次需要）
```bash
# 登录 ADMIN 后取 token（浏览器 F12 → Authorization 头），然后：
curl -X POST -H "Authorization: Bearer <token>" http://localhost/api/v1/admin/search/sync
curl http://localhost:9200/scenic_spot/_count      # 期望 count=24
```
> 说明：mysql:8.0 官方镜像默认**不开** binlog——部署栈的增量同步已按此口径关闭（app.search.sync.binlog-enabled=false），
> ES 数据靠本步的全量同步灌入；后续景点增改后重跑一次 sync 即可（幂等覆盖）。
> 全量同步只需首启做一次；若答辩机网络瞬断导致回答变"模板味"，说明 RAG embedding 降级了，重试即可。

**第 6 步（5 分钟）**：三个答辩演示点
1. **负载均衡**：F12 → Network 多刷首页 → `/api` 响应头 `X-Upstream-Addr` 在 `scenic-backend:8080` 与 `scenic-backend2:8080` 间轮换；或 `docker logs scenic-backend` / `docker logs scenic-backend2` 各接一半 access log
2. **画像闭环**：首页浏览/点赞几次 → `docker exec scenic-redis redis-cli KEYS 'scenic:profile:*'` 出现 key → 等 30s 首页"猜你想看"出现推荐
3. **消息队列**：`docker exec scenic-kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic scenic-track --from-beginning --max-messages 5`

## 常见坑（详见 docs/安装部署文档-第7组-v0.9.md 八条清单）

| 症状 | 解法 |
|---|---|
| 镜像拉不下来 | 走 DaoCloud 前缀（见 images-manifest.txt）；完全离线用 `THIRD_PARTY=1` 导出包 |
| Flink 作业 Redis 写不进 | 提交命令必须带 `--redis-password ""`（容器 Redis 无密码，踩坑 #3） |
| TaskManager 注册超时自杀 | compose 网络别名 jobmanager/taskmanager 已配，别删（踩坑 #4） |
| 中文数据乱码 | 手动导入必须 `--default-character-set=utf8mb4`（踩坑 #5）；容器首启自动 init 的双重编码已修（init/*.sql 头部 `SET NAMES utf8mb4`），若用旧版 init 脚本部署出现乱码，替换新脚本后删卷重建：`docker volume rm digital-human_scenic-mysql-data && docker compose up -d scenic-mysql` |
| ES yellow | 单节点副本未分配，green/yellow 都算正常 |
| Kafka 健康检查 24 次（2 分钟）超时 FAIL | KRaft 冷启动+旧卷恢复实测可超 3 分钟——脚本已放宽到 60 次（5 分钟），重跑即可 |
| Git Bash 下 docker exec 报容器内文件不存在 | MSYS 会把 `/opt/...` 改写成 Windows 路径——用 `//opt` 双斜杠写法（脚本已内置）；`80 端口健康检查 404` 见下一行 |
| `curl localhost/api/v1/health` 返回 404（Server: Apache） | 宿主机 80 被其他 Apache/HTTP 服务（如禅道 apachezt）抢占——`net stop apachezt` 等停掉后重试，流量才回到 Docker 转发 |
| 端口被占 | 6379 被禅道占（本项目容器 Redis 用 6380 宿主映射）、3306 本机 MySQL 在跑——都不影响容器栈，容器内部互访走 service name |

## 与 15 周交付的衔接

本交付包 = 《安装部署文档》v0.9 的可执行形态；终稿补运行截图（docker ps / 健康检查 / Flink UI / LB 响应头）即可。
