# digital-human-backend · 后端服务

景区导览服务 AI 数字人系统（第 7 组）后端工程：Spring Boot 3.5 单体，覆盖认证权限（Sa-Token RBAC）、景点/搜索（ES+IK）、RAG 检索问答（Redis RediSearch 向量库 + DeepSeek-V3）、实时聊天（WebSocket + Kafka 异步落库）、行为画像（Flink 消费）、文件存储（分片/断点续传）、满意度报告、数据大屏、审计中心（AOP + logback 三路日志）。JUnit 57 例全绿。

## 技术栈

| 类别 | 选型 |
|------|------|
| 语言 / 运行时 | JDK 21 |
| 框架 | Spring Boot 3.5（Web + Validation + WebSocket） |
| ORM | MyBatis-Plus 3.5 |
| 数据库 | MySQL 8.0（binlog ROW 增量同步 ES） |
| 缓存 / 会话 / 向量库 | Redis 8（RediSearch 向量引擎，HNSW KNN） |
| 鉴权 | Sa-Token（RBAC，双令牌 access/refresh） |
| 消息队列 | Spring Kafka（埋点/问答异步落库，手动提交 offset） |
| 全文搜索 | Spring RestClient + Elasticsearch 8.15（IK 分词） |
| AI | DeepSeek-V3 + Qwen3-Embedding-0.6B（硅基流动 OpenAI 兼容端点） |

## 环境要求

- JDK 21（Temurin）、Maven 3.6.3+
- MySQL 8.0（本地或 Docker）
- Redis 8（127.0.0.1:6380，容器 `redis:8.0` 内置 RediSearch——RAG 向量检索依赖）
- Kafka（`docker compose -f deploy/docker-compose.kafka.yml up -d`）

## 快速启动

```bash
# 1. 初始化数据库（仓库根目录执行，五段式脚本）
mysql -u root -p < mysql/init/01_create_db.sql
mysql -u root -p scenic_tour < mysql/init/02_tables.sql
mysql -u root -p scenic_tour < mysql/init/03_init_data.sql
mysql -u root -p scenic_tour < mysql/init/04_rbac_tables.sql
mysql -u root -p scenic_tour < mysql/init/05_audit_tables.sql

# 2. 数据库/云能力密钥放 application-local.yml（已 .gitignore，参考 application-local.yml.example）

# 3. 启动
cd backend
mvn compile spring-boot:run

# 4. 验证
curl http://localhost:8080/api/v1/health
```

返回示例（统一响应结构 `Result{code, message, data, traceId}`，成功 code=0）：

```json
{
  "code": 0,
  "message": "success",
  "traceId": "6f1c9a2e",
  "data": {
    "app": "digital-human-backend",
    "status": "UP",
    "components": { "mysql": "UP", "redis": "UP", "kafka": "UP" }
  }
}
```

## 目录结构

```
backend
├── pom.xml
└── src/main
    ├── java/com/scenic/digitalhuman
    │   ├── controller                     # 接口层（Sa-Token 注解鉴权）
    │   ├── service                        # 业务层
    │   ├── mapper                         # 数据访问层
    │   ├── entity                         # 实体层（对应数据库设计 18 表）
    │   ├── config                         # Sa-Token / MyBatis-Plus / Kafka / ES 配置
    │   ├── aop                            # @OperationLog 操作日志切面
    │   ├── flink                          # 行为画像消费侧
    │   └── common                         # Result 统一响应、全局异常处理
    └── resources
        ├── application.yml                # 公共配置（active: dev）
        ├── application-dev.yml            # 本地开发（localhost）
        ├── application-docker.yml         # Docker 部署（compose 服务名）
        └── mapper                         # MyBatis XML
```

## 接口约定

- 统一前缀 `/api/v1`（62 条契约见 docs/接口设计说明书；健康检查 `/api/v1/health`）
- 统一响应 `Result{code, message, data, traceId}`：code=0 成功、4xxxx 业务错误、5xxxx 系统错误
- 异常一律由 `GlobalExceptionHandler` 兜底，不向前端泄露堆栈

## 代码规范

- 遵循《项目代码规范与协作规范》（仓库 docs/ 目录）
- IDEA 安装 Alibaba Java Coding Guidelines 插件，提交前扫描通过

## 分支说明

本工程按功能分支开发，通过 PR 合入 `main`，不直接推送 `main`。
