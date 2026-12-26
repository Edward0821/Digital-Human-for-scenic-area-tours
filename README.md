# Digital Human for Scenic Area Tours · 景区导览服务 AI 数字人

> 软件工程课程设计（2024级）· 第 7 组 · 团队 6 人 · 组长：Edward0821

## 项目简介

面向景区的 AI 数字人导览服务：游客可通过**文字 / 语音问答**获取景点信息，数字人形象实时交互，支持**拍照识景**；管理端提供**知识库管理**、形象配置、游客感受度报告与数据大屏。

## 技术栈

- 后端：Spring Boot 3.5 + MyBatis-Plus + MySQL 8（binlog ROW）+ Redis 8/RediSearch（RAG 向量检索，Jedis 原生命令）+ Sa-Token（鉴权）+ Spring Kafka（异步落库）+ Spring WebSocket（实时聊天）+ Spring RestClient（ES 全文搜索）+ mysql-binlog-connector（增量同步）
- 前端：Vue3 + Vue Router + axios + Element Plus + 原生 WebSocket + Web Speech API（ASR 输入）+ ECharts（数据大屏）
- AI：DeepSeek-V3（RAG 生成，硅基流动托管）+ Qwen3-Embedding-0.6B（1024 维向量化）+ Qwen3-VL（拍照识景多模态）+ CosyVoice2（云端 TTS，浏览器 SpeechSynthesis 双链降级）——OpenAI 兼容双端点
- 部署：Docker Compose 一键交付（Nginx:80 负载均衡双后端 + Kafka / ES+IK / Redis 8 / Flink / MySQL / 双后端实例，start-all 脚本 30 分钟验收线）

## 目录结构

```
├─ docs/        # 需求分析 / 功能规格 / 接口设计 / 数据库设计 / 安装部署 / 源程序提交清单（docx 生成脚本同源）
├─ backend/     # Spring Boot 3.5 后端工程（含 README、57 例 JUnit）
├─ frontend/    # Vue3 前端工程（含 README）
├─ flink-job/   # Flink 行为画像实时计算作业
├─ tools/       # 100 题自动评测脚本（eval-g6）
├─ deploy/      # Docker Compose 编排 + delivery 一键交付包（start-all / export-images / sync-search）
├─ mysql/       # 数据库五段式初始化脚本（01 建库建账号 / 02 建 14 表 / 03 初始数据 / 04 RBAC / 05 审计）
└─ README.md
```

## 快速启动

**方式 A：一键部署（推荐，仅依赖 Docker Desktop）**

```bash
cd deploy/delivery
./start-all.sh          # Windows: .\start-all.ps1
# 脚本自动完成：依赖健康检查 → 导入镜像 → compose up 拉起全栈
# 浏览器访问 http://localhost（ES 索引初始化：powershell -File sync-search.ps1）
```

**方式 B：源码部署（开发调试）**

```bash
# 0. 初始化数据库（本机 MySQL；Docker 部署则由容器自动执行同批脚本）
mysql -u root -p < mysql/init/01_create_db.sql
mysql -u root -p scenic_tour < mysql/init/02_tables.sql
mysql -u root -p scenic_tour < mysql/init/03_init_data.sql
mysql -u root -p scenic_tour < mysql/init/04_rbac_tables.sql
mysql -u root -p scenic_tour < mysql/init/05_audit_tables.sql

# 1. 后端（JDK 21 + Maven）；数据库密码放 src/main/resources/application-local.yml
#    依赖：scenic-redis 容器（127.0.0.1:6380，redis:8.0 内置 RediSearch——RAG 向量检索用；
#    本机 6379 若被禅道占用不可用）+ Kafka（docker compose -f deploy/docker-compose.kafka.yml up -d）
cd backend && mvn compile spring-boot:run   # http://localhost:8080/api/v1/health

# 2. 前端（Node.js 22）
cd frontend && npm install --registry=https://registry.npmmirror.com
npm run dev                             # http://localhost:5173（已代理 /api 与 /ws → 8080）
```

> 完整部署说明（容器栈 → 应用 → 初始化 → 验证 → 12 条坑清单）见 `docs/第7组-景区导览服务AI数字人系统安装部署说明书.docx`。

- 游客问答：`/`，实时聊天（WebSocket）：`/chat`，管理后台：`/admin`
- 文件存储演示（大文件分片/断点续传/小文件批量/下载进度条）：`/files`

详细说明见 [backend/README.md](backend/README.md) 与 [frontend/README.md](frontend/README.md)。

## 分支与协作

- `main`：仅通过 PR 合入，不直推
- `backend` / `frontend`：前后端功能分支
- `doc/姓名`：文档分支，每人维护自己的
- 规范见 [docs/项目代码规范与协作规范.md](docs/项目代码规范与协作规范.md)

## 进度

- [x] 定题 / 破题分析 / 架构 / 分工
- [x] 仓库联通 + 项目骨架
- [x] 代码规范成文：《项目代码规范与协作规范》v0.2
- [x] 需求分析文档（用例图 / 时序图 / 类图 / 状态转换图 / 功能架构图 + 数据项字典，8图17表；数据库终版扩展为 18 表）
- [x] 前后端脚手架（可编译、可启动、联调探活打通）
- [x] 数据库：14 表三段式 SQL（共享表空间 ts_scenic / 最小权限业务账号 / INSERT IGNORE 幂等）
- [x] API 契约冻结：62 接口 / 14 模块（接口清单 v1.8 + OpenAPI 3.0 JSON + Apifox 已导入联调；本期落地 51 条核心实现，知识库在线管理、路线管理等契约预留）+ WS 端点 /ws/qa
- [x] 接口设计说明书 docx（脚本从 OpenAPI JSON 自动生成，定义与文档同源）
- [x] 动静分离部署：deploy/ 四容器验收全绿（80 单入口 / 静态 7 天缓存 / /api 反代 / SPA 兜底）
- [x] 文件存储模块：大文件分片上传（单片 md5 校验坏块重传、缺片核对、FileChannel 重组、整体终校）、断点续传（上传分片续传 + 下载 Range/206）、小文件批量直传、下载进度条（`/files` 演示页）
- [x] 权限认证（第九周）：Sa-Token 框架 RBAC 全套——注册/登录（密码+图形验证码 / 邮箱验证码双方式）/登出/刷新令牌/忘记密码/权限管理页（`/perm`），JUnit 8 用例
- [x] 高并发三件套（第十周）：Nginx 网关限流（limit_req）+ Redis 热点问答缓存（INCR 原子计数）+ Kafka 问答记录异步落库（手动提交 offset，杀进程补数据实测）
- [x] 实时聊天（第十一周）：WebSocket 全双工（`/chat`）——服务端发号 seq / 双端幂等 / 心跳 30s / 指数退避重连 / lastSeq 游标补拉；前端提速三件（gzip / 图片懒加载 / canvas 压缩）+ Lighthouse 慢页面分析报告
- [x] 全文搜索（第十三周）：ES + IK 中文分词 + BM25 相关度 + em 高亮（SEARCH-1/2/3）；binlog→Kafka→ES 增量同步（伪装从库订阅 ROW 行事件，INSERT/UPDATE/DELETE 实测全通）
- [x] 行为画像闭环（第十三周）：TRK-1 埋点 → Kafka（按 sessionId 分区）→ Flink 滑动窗口 → Redis 画像 → REC-1 个性化推荐（LIKE 权重高于浏览实测正确）
- [x] RAG 检索问答（第十四周 G3）：13 篇语料切 56 片 → Qwen3-Embedding 向量化 → Redis HNSW KNN top4 → DeepSeek 有据生成（语料无命中兜底话术防编造；STUB 降级预案；RAG 管理三口 + 100 题评测盲测无编造）
- [x] 数字人形象（第十四周 DH-6）：2D 虚拟形象 + speechSynthesis 语音播报 + 说话中动效 + AI 口型视频挂载位预留；G6 评测预演（100 题自动评测脚本 + 双人评阅表）+ 安装部署文档 v0.9 + 大屏增强（热门问题 Top10/倒计时/分块降级）
- [x] 审计中心（第十二周）：logback 系统日志 + AOP 操作日志（@OperationLog 切面）+ 登录日志三路，`/audit` 三页（跨页排序 / 级别过滤）
- [x] 拍照识景（追加 D）：Qwen3-VL 多模态识别 + 景点库对账防编造 + 一键挂问答
- [x] 语音全链（第十五周 G4）：浏览器 Web Speech ASR 输入 + CosyVoice2 云端 TTS 播报 + 双链降级（云 TTS 失败自动切浏览器 SpeechSynthesis）
- [x] 满意度闭环（第十五周）：QA-2 好评/差评评价（防 IDOR 归属校验）→ RPT-5~7 满意度报告页（好评率/14 天趋势/差评×热门交叉）→ 数据大屏 ECharts
- [x] 一键交付（第十五周卡 C）：deploy/delivery 一键部署流水线（镜像 save/load + start-all 健康检查启动）+ 双实例共享卷分片上传 + sync-search ES 同步脚本；部署实测三轮端到端
- [x] 界面与体验优化：登录统一跳转首页、全站统一渐变主题、审计中心风格统一、最近搜索与热门推荐接入真实数据
- [x] 期末文档终稿：功能规格说明书 / 安装部署说明书 / 源程序提交清单 / 数据库设计（18 表）
- [ ] 系统操作手册 + 演示视频
