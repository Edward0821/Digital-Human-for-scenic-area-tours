# 答辩 PPT 大纲（第 7 组 · 14 页 · 组长讲技术架构与演示）

> 对应评分标准：整体设计 20 分（组长负责讲解技术架构和演示功能）+ 系统部署 10 分。
> 原则：架构图页必须可现场指认；演示页与《全流程演示脚本》幕次一一对应；每页右上角小字标注对应考核点。

---

## P1 封面
- 标题：景区导览服务 AI 数字人系统（第 7 组）
- 副标题：RAG 问答 · 多模态识景 · 云端语音 · 实时画像
- 组长/成员名单 + 仓库地址（github.com/Edward0821/Digital-Human-for-scenic-area-tours）

## P2 目录 + 系统一句话
- "一个真实可跑的景区数字人系统：6 个子系统、62 个接口、57 个单元测试、一键镜像部署"
- 目录：架构 → 数据流 → 技术亮点 → 演示动线 → 部署 → 测试 → 总结

## P3 系统总体架构（★核心页，可现场指认）
- 分层图：Vue3 + ECharts 前端 → Nginx（负载均衡/动静分离/代理）→ Spring Boot ×2 实例（Sa-Token 鉴权 / MyBatis-Plus）→ MySQL + Redis(RediSearch) + Kafka + Elasticsearch + Flink
- 每个箭头标数据流：埋点→Kafka→Flink→Redis 画像；binlog→Kafka→ES 索引；RAG：语料→切片→向量库→KNN→DeepSeek
- 讲稿："左右分层、中间消息解耦——前后分离，五件中间件各司其职，这就是整体设计的骨架。"
- 考核点：整体设计 20 分 · 成熟框架清单全命中（Vue/ECharts/Spring Boot/MyBatis-Plus/Redis/权限框架/ES*/消息队列*/Nginx 动静分离）

## P4 技术架构明细：后端模块图
- 14 模块 62 接口：认证(AUTH)/游客档案/景点(SPOT)/路线/问答(QA)/文件(FILE)/审计/权限(RBAC)/埋点(TRK)/推荐(REC)/搜索(ES)/字典(DICT)/报告(RPT)/识景
- 全局横切：统一 Result 信封、全局异常 10001/10002/50000 精确分级、操作日志 AOP、Sa-Token + Redis 会话
- 讲稿："62 个接口全部契约先行，校验-异常-日志三件套横切所有模块。"

## P5 数据库与数据流
- 18+ 张表 ER 主干：sys_user→sys_user_role→sys_permission（RBAC）；visitor 1:1 user；qa_record 问答流水；scenic_spot 景点库
- 两条实时流：① 埋点削峰（Kafka LAG 观察）② binlog 增量（mysql-binlog-connector 伪装从库）
- 讲稿："数据不出库、变更不重跑——binlog 让 ES 索引秒级自动跟进。"

## P6 亮点① RAG 问答防编造（组长主讲）
- 流程：13 篇官方语料 → 300~500 字切片 56 片 → Qwen3-Embedding(1024 维) → RediSearch HNSW → KNN top4 → DeepSeek-V3 生成
- **防编造三道闸**：检索 min-score 0.35 门槛 / 语料外如实拒答 / 每题答案带出处
- 证据：评测 100 题 92% 准确、零编造（G6 评测报告 CSV 可查）
- 讲稿："大模型只负责组织语言，事实全部来自检索——这是景区场景的负责任做法。"

## P7 亮点② 语音全链：云端 TTS + 双链降级
- 链路图：ASR（浏览器 SpeechRecognition）→ RAG 问答 → TTS（CosyVoice2 云端真音色 anna/claire/diana）→ 失败自动降级浏览器本地 speechSynthesis
- 形象/声音由 sys_dict 字典驱动，管理端改字典前端即生效
- 讲稿："语音不是演示摆设——三次降级预案，每一级都有真实可用行为。"

## P8 亮点③ 多模态识景 + 对账防编造
- 流程：拍照 → Qwen3-VL 识别 → 置信度门槛 0.3 → 与景点库精确/LIKE 对账（多条歧义不硬选）→ 命中出详情卡片
- 实测：乐山大佛照片置信度 0.99 命中；空白图/库外图如实拒答
- 讲稿："识景和 RAG 共用同一条'不编造'原则——AI 可以说不知道，不可以编。"

## P9 亮点④ 实时画像闭环（Flink + Kafka）
- 闭环图：前端埋点 → Kafka 削峰 → Flink 滑动窗口权重聚合（EXPOSE=1/CLICK=3/LIKE=5/UNLIKE=-3 负向）→ Redis 画像 Hash → 推荐位 30s 刷新
- 讲稿："完整的实时数仓闭环，负向信号都进画像——取消点赞会让景点沉底。"

## P10 演示动线（过渡页，切浏览器）
- 9 幕缩略图 + 对应脚本幕次编号（与《全流程演示脚本》一致）
- 讲稿："接下来按真实用户旅程走一遍，所有页面都是真数据。"

## P11 部署：一键镜像 + Nginx 三项（系统部署 10 分现场指认）
- 左：deploy/delivery 四件套（export-images.sh / start-all.sh / manifest / README 30 分钟验收线）
- 右：nginx 配置截图——upstream 双实例轮询（负载均衡）、静态 /api 分流（动静分离）、/api /ws 反代（代理）；X-Upstream-Addr 响应头截图
- 讲稿："镜像文件随包提供，干净机器 30 分钟一键起全栈；评分标准的三个重点词在这张配置截图里可逐条指认。"

## P12 测试：五层全流程（对应老师 JUnit/LoadRunner/Diffblue 清单）
- 表格：JUnit 57 例全绿 / Apifox 62 接口 13 场景 / JMeter P95=20ms + 限流 320 公式吻合 / Sonar Bug 3→0 / ZAP FAIL 0 / Diffblue 12 例 AI 生成+人工评审
- 缺陷闭环图：发现→登记→修复→复测六连→关闭（BUG-001 案例）
- （此处切《测试演示一页纸》3 分钟动线现场演示）

## P13 安全设计（穿插亮点，防抽检）
- BCrypt 慢哈希 + DUMMY_HASH 防时序 / 登录限流 5 次/分 / 双令牌轮换 / XSS 转义 / CSP 白名单 / jasypt 配置加密
- 扫描证据：ZAP FAIL 0、Sonar Security Review A

## P14 总结 + 仓库
- 数字墙：62 接口 / 57 单测 / 24 景点 / 56 语料片 / 13 场景 / 1.1G 镜像包
- 仓库地址 + 冻结 tag（freeze-1219）+ 组员分工确认（每人主讲类别）
- 致谢 + Q&A

---

## 制作要点
- 模板：深色科技风或学校模板皆可；架构图用 drawio/pptx 原生形状画（勿贴模糊截图）
- 每页右上角小字：对应考核点（整体设计/部署/技术答辩类别）
- 演示页（P10）保持一句话即可——真正切换到浏览器演示
- 字号：标题 ≥28pt，正文 ≥18pt；架构图线条 ≥2pt（投影可读）
