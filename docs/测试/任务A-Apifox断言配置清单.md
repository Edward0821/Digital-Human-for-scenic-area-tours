# 任务 A：Apifox 接口测试集——断言配置清单（62 接口口径）

> 第十四周任务 A 交付物之一。本文档 = Apifox 里逐接口配断言的**照抄清单** + 测试集组织方案 + 坑位说明。
> 依据：后端 Controller 源码（main，2026-12-13）+ 任务分工文档 + 契约 v1.8 口径。
> 分工：Apifox 里的导入/配置/运行由人做；本文档负责"每个接口断言写什么"。

## 〇、全局口径（先读这 5 条）

1. **三件套断言**（所有 62 接口统一）：`HTTP 状态码 = 200`、`$.code = 0`、`$.traceId 存在且为字符串`
   ⚠️ 代码未开 snake_case，JSON 实际字段是 **traceId**（驼峰）；契约文档写 trace_id 的，以实际响应为准
2. **错误码以代码为准**（GlobalExceptionHandler/ErrorCode，全项目 HTTP 200 + 业务码）：
   `10001` 参数错 / `10002` 载荷超限 / `10004` 未登录 / `20004` 无权限 / `20006` 接口不存在 / `50000` 系统错误
   （任务文档里"401xx"是旧口径，断言按上表写）
3. **可测范围**：main 当前已合并 **45 口可测**（12 控制器 42 口 + RAG 3 口）；契约 62 口中其余 **17 口**（KB/DH/RPT 报告/visitors/routes/dicts 六模块）控制器未合 main——断言按模板预留，一键运行集先排除，报告里注明口径
4. **匿名接口不加 token**：auth 全部、health、scenic-spots、search、routes、dicts、qa、track、recommend、files/simple（Sa-Token PUBLIC_PREFIXES）；管理类必须 ADMIN token
5. **WS /ws/qa 不进 HTTP 测试集**（握手鉴权在 handler 内做）——报告用前端聊天页演示代替，注明即可

## 一、Apifox 前置配置（5 步）

1. **导入契约**：向组长要 `scenic-api-apifox.json`（Apifox 云端项目导出 v1.8）导入；之前用过 Apifox 联调的可跳过
2. **建环境**「本地开发」：`baseUrl = http://localhost:8080/api/v1`
3. **登录态自动注入**：建一个「登录前置」接口用例（POST /auth/login，管理员账号），后置脚本提取返回里的 token 字段写入环境变量 `{{token}}`；全局 Header 加 `Authorization: Bearer {{token}}`（首次联调确认 data 里 token 字段实际名字，`data.token` 或 `data.satoken`）
4. **启动全栈**：kafka/search(elasticsearch)/redis/flink + backend + frontend 都要起（search 组用例需要 ES 有数据）
5. **测试集顺序**：AUTH 组排第一（后续管理接口依赖登录态）

## 二、逐接口断言清单——可测 45 口

> 表格列：断言 = 三件套之外追加的关键字段断言；反例 = 该模块至少配一条的反例/边界用例。

### 组 1：AUTH（8 口，匿名，最先跑）

| # | 接口 | 断言（三件套之外） | 反例/边界 |
|---|---|---|---|
| 1 | POST /auth/register | `$.data` 含用户标识字段 | 用户名已存在 → code≠0；密码过短 → code=10001 |
| 2 | POST /auth/login | `$.data` 中 token 字段非空字符串 | 错误密码 → code≠0；验证码错 → code≠0 |
| 3 | POST /auth/logout | data 无需断言（code=0 即可） | 未登录调 logout 不 500 |
| 4 | POST /auth/refresh | 刷新后拿到新 token | 无效 refresh token → code≠0 |
| 5 | GET /auth/me | `$.data` 含 username（需先登录） | 未登录 → code=10004 |
| 6 | GET /auth/captcha | `$.data` 非空（含验证码 id/图） | — |
| 7 | POST /auth/email-code | code=0 | 邮箱格式非法 → code=10001 |
| 8 | POST /auth/reset-password | code=0 | 验证码错误 → code≠0 |

### 组 2：HEALTH（1 口，匿名）

| # | 接口 | 断言 | 反例 |
|---|---|---|---|
| 9 | GET /health | code=0（探活口径可放宽到 HTTP 200） | — |

### 组 3：SPOT（5 口，公开；点赞类需登录态）

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 10 | GET /scenic-spots?page=&size=&name= | `$.data.total` 数字、`$.data.has_more` 布尔、`$.data.list` 数组且 `list[0].spot_id` 是**字符串**（防 2^53 口径） | `page=0` → code=10001（BAD_PARAM）；name 过滤命中数 ≤ 全量 |
| 11 | GET /scenic-spots/{spotId} | `$.data.spot_id` 字符串且等于入参 | 不存在的 id → code=20006 |
| 12 | POST /scenic-spots/{itemId}/like | 返回点赞后状态字段 | 未登录 → code=10004 |
| 13 | DELETE /scenic-spots/{itemId}/like | code=0 | 重复取消不 500（幂等口径按代码） |
| 14 | GET /scenic-spots/likes | 返回当前登录人点赞列表（数组） | 未登录 → code=10004 |

### 组 4：SEARCH（3 口，公开；sync 是 ADMIN）

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 15 | GET /search?q= | `$.data.list` 是数组、元素含 `highlight_name` 字段 | 先跑 #17 sync 保证 ES 有数据；空命中 → list=[]，code 仍=0 |
| 16 | GET /search/suggest?q= | `$.data`（或 data.list）为字符串数组 | q 为空串 → code=10001 |
| 17 | POST /admin/search/sync | code=0（ADMIN） | 未登录 → code=10004 |

### 组 5：QA（5 口，公开/可选登录）

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 18 | POST /qa（QA-1） | **超时设 30s**；`$.data.answer` 非空字符串——**严禁断言固定文案**（DeepSeek 生成，每次不同）；`$.data.latencyMs` 数字；`$.data.cached` 布尔。二连问同问题：第二次 `cached=true` 且毫秒级 | 问题 >500 字 → code=10002；interactionType=VIDEO → 业务码 BAD_FORMAT |
| 19 | GET /qa/sync | code=0 | — |
| 20 | POST /qa/records/{recordId}/feedback | code=0；satisfaction 写入成功 | **重复评价 → code=20007**（409 语义）；换 session 评价他人记录 → code=20003（水平越权示范） |
| 21 | GET /qa/records?sessionId=&page=&size= | 三件套分页：`data.total` 数字 + `data.has_more` 布尔 + `data.list` 数组 | `page=0` → code=10001 |
| 22 | GET /qa/hot-questions | `$.data.list` 数组（元素含问题文本+频次） | 无数据时 list=[]、code=0 |

### 组 6：FILES（6 口；simple 可选登录，其余 ADMIN）

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 23 | POST /files/init | `$.data` 含文件 id | 非法参数 → code=10001 |
| 24 | GET /files/{id}/progress | `$.data` 含进度字段（数字） | 不存在 id → code=20006 |
| 25 | PUT /files/{id}/chunks/{chunkNo} | code=0 | 乱序分片口径按代码 |
| 26 | POST /files/{id}/complete | code=0 | 未传完就 complete 的口径按代码 |
| 27 | POST /files/simple | `$.data` 含文件 id/URL | 超限文件 → code≠0（限流/大小上限按代码） |
| 28 | GET /files/{id}/download | HTTP 200 且有内容流 | 不存在 id → code=20006 |

### 组 7：TRK（1 口，匿名）⚠️ 限流坑

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 29 | POST /track | 契约口径 HTTP **202**（按实际响应核对）；非法 event_type → code≠0 | **60 次/分·IP 限流**：批量测试会被限，断言里接受限流响应（429 类）或在报告说明；events 超 50 条 → code≠0 |

### 组 8：REC（1 口，匿名）

| # | 接口 | 断言 | 反例 |
|---|---|---|---|
| 30 | GET /recommend?sessionId=&size=6 | `$.data.list` 数组、元素含 `itemId`+`score`；**无画像时 list=[]（绝不返回假数据）** | 未上报过行为的新 sessionId → list=[] 且 code=0 |

### 组 9：RPT/DASH（2 口，ADMIN）

| # | 接口 | 断言 | 反例 |
|---|---|---|---|
| 31 | GET /admin/dashboard/realtime | `$.data` 含 pv/totalQa/avgLatency，均为数字 | 未登录 → code=10004；普通用户 → code=20004 |
| 32 | GET /admin/dashboard/trends | `$.data` 含近 7 天趋势数组（元素 date+count）+ 满意度分布 | 同上 |

### 组 10：LOG（3 口，ADMIN）

| # | 接口 | 断言 | 反例 |
|---|---|---|---|
| 33 | GET /admin/logs/system | 分页三件套（total/has_more/list） | 未登录 → code=10004 |
| 34 | GET /admin/logs/operations | 分页三件套 | **任务文档点名反例：未登录访问 → code=10004** |
| 35 | GET /admin/logs/logins | 分页三件套 | 同上 |

### 组 11：PERM（7 口，ADMIN）

| # | 接口 | 断言 | 反例 |
|---|---|---|---|
| 36 | GET /permissions | data 数组 | 未登录 → code=10004 |
| 37 | POST /permissions | code=0 | 权限名重复 → code≠0 |
| 38 | GET /roles | data 数组 | — |
| 39 | GET /roles/{roleId}/permissions | data 数组 | 不存在 roleId → code=20006 |
| 40 | PUT /roles/{roleId}/permissions | code=0 | 同上 |
| 41 | GET /users | 分页三件套 | 普通用户访问 → code=20004 |
| 42 | PUT /users/{userId}/roles | code=0 | 不存在 userId → code=20006 |

### 组 12：RAG（3 口，ADMIN；第十四周 G3 新增）

| # | 接口 | 断言 | 反例/边界 |
|---|---|---|---|
| 43 | GET /admin/rag/status | `$.data.ready` 布尔、`$.data.indexedDocs` 数字 | 未登录 → code=10004 |
| 44 | GET /admin/rag/try?q= | `$.data.grounded` 布尔、`$.data.sources` 数组 | 语料无覆盖的问题 → grounded=false 仍 code=0 |
| 45 | POST /admin/rag/reindex | **不进一键运行集**（重建向量索引+消耗 embedding 额度）；单独跑一次截图留档即可 | — |

## 三、预留模板——契约有、代码未合 main 的 17 口

> 涉及模块（SaTokenConfig 已定义前缀，控制器随对应分支合并后按同口径补）：
> **KB** `/api/v1/knowledge-docs`（ADMIN）｜**DH** `/api/v1/digital-humans`（ADMIN）｜**RPT 报告** `/api/v1/reports`（ADMIN）｜**visitors** `/api/v1/visitors`（本人）｜**routes** `/api/v1/routes`（公开）｜**dicts** `/api/v1/dicts`（公开）

每个接口的预留断言模板（合并后照填）：
- 三件套照配（HTTP 200 / code=0 / traceId 存在）
- 列表类：total 数字 + has_more 布尔 + list 数组 + 列表元素 id 为字符串
- 每模块至少 1 条反例：管理类「未登录 → 10004」；公开类「非法参数 → 10001」
- 补齐后加进一键运行集对应分组，并在报告"覆盖说明"里把 45→62 补齐记录写清楚

## 四、一键运行集组织

```
测试集「全量回归」运行顺序：
  1. AUTH 组（拿 token）
  2. HEALTH / SPOT / SEARCH（先 sync）/ DICTS / ROUTES（公开读）
  3. QA 组（QA-1 首问 5~8s，组内串行）
  4. TRK（只跑 1~2 条，避开 60/min 限流）
  5. REC
  6. FILES ADMIN 组
  7. PERM / LOG / RPT-DASH / RAG status+try（ADMIN 组）
  8. 反例/边界组（集中放，方便报告单看）
排除：POST /admin/rag/reindex、WS /ws/qa
```

## 五、运行 + 报告留档（验收对照）

1. 本地全栈起好后，Apifox「测试」→ 一键运行全量回归
2. 结果处理：全绿最好；失败项先分清 **bug**（走登记→fix 分支→复测闭环，群里说）还是**环境/口径问题**（在报告标注原因）
3. 导出 HTML 报告 → 存 `docs/测试/任务A-Apifox测试报告-{日期}.html` + 本清单文件一起 push（分支建议 `docs/apifox-test-set`）
4. 答辩口径三句话：
   - 选 Apifox 是因为契约本来就维护在 Apifox，断言长在契约上，测的是**业务逻辑正确性**（回应老师"格式检查用插件就够了"）
   - 覆盖三件套 + 关键字段类型断言 + 每模块反例/边界（老师点名的测试重点）
   - QA-1 的 RAG 答案内容每次不同，所以只断非空和结构——这是**测试口径设计**，不是漏测

## 附：可测接口数对账

| 来源 | 数量 |
|---|---|
| AUTH 8 + HEALTH 1 + SPOT 5 + SEARCH 3 + QA 5 + FILES 6 + TRK 1 + REC 1 + DASH 2 + LOG 3 + PERM 7 | 42 |
| RAG 3（reindex/status/try） | 3 |
| **main 可测小计** | **45** |
| 契约预留（KB/DH/RPT 报告/visitors/routes/dicts） | 17 |
| **契约 v1.8 总计** | **62** |
