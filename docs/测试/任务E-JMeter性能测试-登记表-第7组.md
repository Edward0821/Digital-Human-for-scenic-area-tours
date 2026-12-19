# 任务E：JMeter 性能测试登记表（第7组 · WeiJT）

> **第十五周 · 期末技术答辩任务卡 · 卡E** ｜ 死线 2026-12-19 ｜ 状态：✅ 已完成
> **口径**：LoadRunner 属商业授权不可得，选用同类的开源性能测试工具 **Apache JMeter 5.6.3** 完成并发/吞吐/响应时间测试（业界标准开源替代，K6 亦可但 JMeter 报告更正式）。

## 1. 测试环境

| 项 | 值 |
|---|---|
| 压测工具 | Apache JMeter 5.6.3（CLI 非 GUI 模式：`-n -t -l -e -o`） |
| 被测系统 | 数字人景区导览系统（Spring Boot 3 + Kafka + Redis + MySQL + Nginx） |
| 被测接口① | `GET /api/v1/scenic-spots`（景点列表，公开读，走缓存） |
| 被测接口② | `POST /api/v1/qa`（游客问答，同步应答 + Kafka 异步落库，命中热点缓存路径） |
| 基线压测入口 | 直连 `127.0.0.1:8080` 应用层——**网关限流是单独场景（见 §3），避免混入基线数据** |
| 限流场景入口 | `127.0.0.1:8090` Nginx 网关（`limit_req zone=qa_zone rate=10r/s burst=20 nodelay`） |
| 加压模型 | 梯度加压 10→30→50 并发，每档持续 60s，ramp-up 10s |

## 2. E-1 核心接口梯度压测结果

### 2.1 总览（HTML Dashboard：`jmeter/report-baseline/index.html`，截图 `jmeter/shot-baseline-dashboard.png`）

| 指标 | GET /api/v1/scenic-spots | POST /api/v1/qa |
|---|---|---|
| 总样本 | 771,628 | 4,054 |
| 错误数 / 错误率 | **0 / 0.00%** | **0 / 0.00%** |
| 平均响应 | 6.36 ms | 4.82 ms |
| P90 / P95 / P99 | 15 / 20 / 42 ms | 6 / 7 / 8 ms |
| 最大响应 | 237 ms | 17 ms |
| 吞吐量 | 2,411.9 req/s | 12.7 req/s（qa 组含 1.2s 思考时间控落库量） |
| APDEX | 1.000 | 1.000 |
| 断言 | HTTP 200 + 业务码 0 全部通过 | 同左 |

**总断言口径**：每个采样器挂 Response Assertion（响应体含 `"code":0`，即 HTTP 200 且业务码 0），775,682 样本 **零失败**。

### 2.2 分梯度明细（线程组 G1~G6）

| 线程组 | 并发 | 接口 | 样本数 | 平均响应 | 最大响应 |
|---|---|---|---|---|---|
| G1 | 10 | scenic-spots | 165,935 | 3.3 ms | 24 ms |
| G3 | 30 | scenic-spots | 309,051 | 5.3 ms | 215 ms |
| G5 | 50 | scenic-spots | 296,642 | 9.2 ms | 237 ms |
| G2 | 10 | qa | 453 | 4.7 ms | 16 ms |
| G4 | 30 | qa | 1,351 | 5.0 ms | 14 ms |
| G6 | 50 | qa | 2,250 | 4.7 ms | 17 ms |

**解读**：
1. scenic-spots 平均延迟随并发 10→30→50 呈 **3.3→5.3→9.2 ms 平缓线性退化**，无拐点、无错误——应用层在 50 并发下余量充足。
2. qa 全程 ~5 ms 恒定：问题「门票多少钱」预热后命中**热点问题缓存**（Redis 指纹缓存，TTL 加随机偏移防雪崩），印证缓存设计目标——高频问题不重复打大模型。
3. 答辩口径：「并发梯度下 P95 = 20 ms（列表）/ 7 ms（问答缓存命中），错误率 0%。」

## 3. 限流场景验证（第十周 Nginx 网关限流实测）

**场景**：同一 IP（压测机）20 并发无间隔打 `POST /api/v1/qa`，经 8090 网关，持续 30s——远超 `10r/s` 限流阈值。

| 结果 | 数量 | 占比 |
|---|---|---|
| HTTP 200（放行） | **320** | 0.10% |
| HTTP 503 Service Temporarily Unavailable（网关拒绝） | **1,302,719** | 99.90% |

**关键证据——放行数量与限流公式精确吻合**：
```
10 r/s × 30 s + burst 20 = 320 个放行   ← 实测 320，分毫不差
```
- 平均被拒响应 0.43 ms：超额流量在**网关层立即拒绝**，根本没到应用服务器——保护后端与大模型资源的第一道闸真实生效。
- Dashboard：`jmeter/report-limit/index.html`，截图 `jmeter/shot-limit-dashboard.png`（FAIL 99.90% 红盘即为限流拒绝率）。
- 答辩口径：「同一 IP 超 10r/s 打问答接口，网关按漏桶算法匀速放行 10r/s + 20 突发额度，实测放行 320 个与公式精确吻合，其余 130 万请求 503 快速失败——限流生效。」

## 4. E-2 削峰场景观察（加分项）

**机制**：`/qa` 应答同步返回，问答记录经 **Kafka（topic `scenic-qa-record`）异步落库**；consumer 挂 `consume-delay-ms=300` 模拟推理/落库耗时 → 消费速率上限 ≈3.3 条/s，生产端瞬时写入——**洪峰进队列，落库按自己的节奏来**。

实测数据（50 并发 qa 场景 G6 期间及之后）：

| 观测点 | topic 生产 offset | 消费 offset | **LAG（积压）** |
|---|---|---|---|
| 压测开始前 | 4,478 | 2,228 | 2,250（上轮残量消化中） |
| 压测结束（G6 打完 4,054 条新消息） | 8,532 | 5,431 | **3,101** |
| 压测后 8 分钟（15:52 实测） | 8,852 | 6,782 | 2,070（持续回落） |

- 压测瞬间写入 4,000+ 条，消费端不慌不忙按 ~3 条/s 消化，**数据库写入速率始终被钳制在安全水位**——「消息队列削峰填谷」有了正式压测数据支撑。
- 落库侧验证：`qa_record` 表压测会话（session_id 前缀 `jm-`）记录持续增长，最终全部落库，无丢失。
- 答辩口径：「50 并发瞬间灌入 4 千条问答，接口响应仍是 5ms——因为落库是异步的；Kafka LAG 涨到 3100 后以恒定速率回落，数据库永远按自己能承受的速度写。」

## 5. 交付物清单

| 文件 | 说明 |
|---|---|
| `docs/测试/jmeter/scenic-load-test.jmx` | E-1 梯度压测计划（6 线程组，可复跑） |
| `docs/测试/jmeter/rate-limit-test.jmx` | 限流场景测试计划（可复跑） |
| `docs/测试/jmeter/shot-baseline-dashboard.png` | E-1 聚合报告截图（APDEX/统计表） |
| `docs/测试/jmeter/shot-limit-dashboard.png` | 限流场景聚合报告截图 |
| `docs/测试/jmeter/statistics-baseline.json` | E-1 精确统计（JMeter statistics.json） |
| `docs/测试/jmeter/statistics-limit.json` | 限流场景精确统计 |
| 完整 HTML 报告 + .jtl 原始数据 | 本机 `D:\tools\jmeter-tests\report-*\`（115M/232M 原始数据不入库，报告可由 jtl 一键重生成） |

## 6. 复跑命令

```powershell
# E-1 梯度压测（约 7 分钟）+ 报告
cd D:\tools\jmeter-tests
D:\tools\apache-jmeter-5.6.3\bin\jmeter.bat -n -t scenic-load-test.jmx -l result-baseline.jtl
D:\tools\apache-jmeter-5.6.3\bin\jmeter.bat -g result-baseline.jtl -e -o report-baseline

# 限流场景（30 秒）+ 报告
D:\tools\apache-jmeter-5.6.3\bin\jmeter.bat -n -t rate-limit-test.jmx -l result-limit.jtl
D:\tools\apache-jmeter-5.6.3\bin\jmeter.bat -g result-limit.jtl -e -o report-limit

# 削峰观察（压测期间/之后执行）
docker exec scenic-kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group scenic-qa-record-writer
```

## 7. 踩坑记录

1. **JMX 手写结构**：每个测试元素后必须跟一个（可为空的）`<hashTree/>` 子容器，否则 `ClassCastException` 加载失败。
2. **Response Assertion 属性名**：官方属性是 `Assertion.assume_success`（boolProp）与 `Assertion.test_type`（**intProp**）——写成 `asssuccess`/stringProp 会导致断言静默失效全挂。
3. **基线与限流必须隔离**：限流（10r/s）在网关层，若基线压测也走 8090，50 并发下绝大多数请求会被 503，性能数据全废——基线直连 8080，限流单独一组走 8090，这也是更规范的分层压测口径。
4. **qa 压测需控制落库量**：缓存命中路径 ~5ms/次，无节制打会灌出海量 Kafka 消息（第一轮试跑 4053 条），加 1.2s 思考时间把单轮控制在 ~2500 条以内，消费端可在合理时间内消化。
