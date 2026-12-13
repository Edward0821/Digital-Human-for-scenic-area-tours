# Digital Human for Scenic Area Tours · 景区导览服务 AI 数字人

> 软件工程课程设计（2024级）· 第 7 组 · 团队 6 人 · 组长：Edward0821

## 项目简介

面向景区的 AI 数字人导览服务：游客可通过**文字 / 语音问答**获取景点信息，数字人形象实时交互，支持**拍照识景**；管理端提供**知识库管理**、形象配置、游客感受度报告与数据大屏。

## 技术栈

- 后端：Spring Boot 3.5 + MyBatis-Plus + MySQL 8（binlog ROW）+ Redis 8/RediSearch（RAG 向量检索，Jedis 原生命令）+ Sa-Token（鉴权）+ Spring Kafka（异步落库）+ Spring WebSocket（实时聊天）+ Spring RestClient（ES 全文搜索）+ mysql-binlog-connector（增量同步）
- 前端：Vue3 + Vue Router + axios + 原生 WebSocket + Web Speech API（speechSynthesis 数字人语音播报）
- AI：DeepSeek-V3（RAG 生成，硅基流动托管）+ Qwen3-Embedding-0.6B（1024 维向量化）——OpenAI 兼容双端点；拍照识景 VL / Edge-TTS（规划中）
- 部署：Docker Compose（Kafka / ES+IK / Redis 8 / Flink / 部署栈）；本地演示 Nginx 8090（动静分离 + gzip + 网关限流 + /ws 反代）

## 目录结构

```
├─ docs/        # 规范文档、需求分析文档、接口设计说明书（含 docx 生成脚本）
├─ backend/     # Spring Boot 3.5 后端工程（含 README）
├─ frontend/    # Vue3 前端工程（含 README）
├─ deploy/      # Docker Compose 部署（已落地：Nginx:80 单入口 + 静态缓存 + /api 反代）
├─ mysql/       # 数据库三段式初始化脚本（01 建库建账号 / 02 建 14 表 / 03 初始数据）
└─ README.md
```

## 快速启动

```bash
# 0. 初始化数据库（本机 MySQL；Docker 部署则由容器自动执行同批脚本）
mysql -u root -p < mysql/init/01_create_db.sql
mysql -u root -p scenic_tour < mysql/init/02_tables.sql
mysql -u root -p scenic_tour < mysql/init/03_init_data.sql

# 1. 后端（JDK 21 + Maven）；数据库密码放 src/main/resources/application-local.yml
#    依赖：scenic-redis 容器（127.0.0.1:6380，redis:8.0 内置 RediSearch——RAG 向量检索用；
#    本机 6379 若被禅道占用不可用）+ Kafka（docker compose -f deploy/docker-compose.kafka.yml up -d）
cd backend && mvn compile spring-boot:run   # http://localhost:8080/api/v1/health

# 2. 前端（Node.js 22）
cd frontend && npm install --registry=https://registry.npmmirror.com
npm run dev                             # http://localhost:5173（已代理 /api 与 /ws → 8080）
```

> 完整五段式安装（容器栈 → 应用 → 初始化 → 验证，含踩坑清单）见 `docs/安装部署文档-第7组-v0.9.md`。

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
- [x] 需求分析文档（用例图 / 时序图 / 类图 / 状态转换图 / 功能架构图 + 数据项字典，8图17表）
- [x] 前后端脚手架（可编译、可启动、联调探活打通）
- [x] 数据库：14 表三段式 SQL（共享表空间 ts_scenic / 最小权限业务账号 / INSERT IGNORE 幂等）
- [x] API 契约冻结：62 接口 / 14 模块（接口清单 v1.8 + OpenAPI 3.0 JSON + Apifox 已导入联调）+ WS 端点 /ws/qa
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
- [ ] 语音全链交互（G4，暂定区）+ 拍照识景（可选增强）+ AI 口型视频决议
- [ ] 全部交付物文档终稿 + 演示视频 + 答辩（约第 17 周）
