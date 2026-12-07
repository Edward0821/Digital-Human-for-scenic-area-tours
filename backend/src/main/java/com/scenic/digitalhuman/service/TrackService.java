package com.scenic.digitalhuman.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.controller.TrackController.TrackEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 行为埋点服务（TRK-1 后端，第十三周追加任务一）。
 *
 * 职责链：批量校验 → IP 限流 → 逐条白名单校验 → camelCase→snake_case 转换 → 发 Kafka。
 *
 * 可靠性口径（对照老师原话与链路约定）：
 * - 埋点失败不阻塞：Kafka 不可用/发送异常时静默返回 202，仅记 ERROR 日志——
 *   埋点是"锦上添花"的数据面，绝不能影响游客主流程（与第十周 QA 链路
 *   "MQ 是削峰组件而不是单点依赖"同一设计哲学）。
 * - 消息 key = sessionId：Flink keyBy(sessionId) 滑动窗口按会话聚合依赖此分区，
 *   同会话事件进同一分区保证窗口内有序（与 QA 落库"sessionId 当 key 保顺序"同口径）。
 * - 服务端时间入库：客户端 ts 只透传为 client_ts 参考（web 安全第 19 关）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrackService {

    /** 埋点 topic（与 Flink TrackProfileJob 的 source topic、组长 docker-compose 规划一致） */
    public static final String TOPIC = "scenic-track";

    /** 事件类型白名单（契约 v1.6 模块 12；UNLIKE 为第十二周前端新增，契约文档同步 v1.7） */
    private static final Set<String> EVENT_TYPES =
            Set.of("EXPOSE", "CLICK", "STAY", "LIKE", "UNLIKE", "FAVORITE", "ASK");

    private static final int MAX_BATCH = 50;          // 契约：单批上限 50 条
    private static final int MAX_FIELD_LEN = 64;      // sessionId/itemId 长度上限（前端 track.js 已截断到 64，双保险）
    private static final int RATE_LIMIT_PER_MIN = 60; // 契约：60 次/分·IP
    private static final String RATE_LIMIT_PREFIX = "scenic:track:limit:";

    private final StringRedisTemplate redis;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    /** Kafka 开关（与 QaRecordProducer 同款）：false 时埋点仅记日志后丢弃（无落库兜底面） */
    @Value("${app.kafka.enabled:false}")
    private boolean kafkaEnabled;

    /** TRK-1 主流程：校验 → 限流 → 转换 → 发 Kafka（失败静默） */
    public void report(List<TrackEvent> events, String clientIp, Long loginUserId) {
        // 1. 批量基础校验
        if (events == null || events.isEmpty()) {
            throw new BizException(ErrorCode.BAD_PARAM, "events 不能为空");
        }
        if (events.size() > MAX_BATCH) {
            throw new BizException(ErrorCode.BAD_PAYLOAD, "单批最多 " + MAX_BATCH + " 条埋点事件");
        }

        // 2. 频次限流：60 次/分·IP（复用登录限流的 Redis INCR 模式，AuthService.rateLimit 同款）
        rateLimit(clientIp);

        // 3. 逐条白名单校验（脏数据在入口拦掉，不进 Kafka 不进 Flink）
        for (TrackEvent e : events) {
            validate(e);
        }

        // 4. 发 Kafka：key=sessionId（Flink 按会话聚合依赖此分区），失败静默返回 202
        if (!kafkaEnabled) {
            log.info("[埋点] Kafka 未启用，{} 条埋点仅校验通过后丢弃（测试/无 Kafka 环境）", events.size());
            return;
        }
        long serverTs = System.currentTimeMillis();
        for (TrackEvent e : events) {
            sendQuietly(e, serverTs, loginUserId);
        }
    }

    /** 登录限流同款 INCR 模式：首次写入设 60s 过期，超阈值抛 20005 */
    private void rateLimit(String clientIp) {
        String key = RATE_LIMIT_PREFIX + (clientIp == null ? "unknown" : clientIp);
        Long cnt = redis.opsForValue().increment(key);
        if (cnt != null && cnt == 1) {
            redis.expire(key, Duration.ofMinutes(1));
        }
        if (cnt != null && cnt > RATE_LIMIT_PER_MIN) {
            throw new BizException(ErrorCode.RATE_LIMITED, "上报过于频繁，请稍后再试");
        }
    }

    /** 单条事件白名单校验：枚举、必填、长度（业务码精确到 10001/10003，不用兜底 50000） */
    private void validate(TrackEvent e) {
        if (e == null) {
            throw new BizException(ErrorCode.BAD_PARAM, "events 中存在空事件");
        }
        String type = e.eventType() == null ? "" : e.eventType().trim().toUpperCase();
        if (!EVENT_TYPES.contains(type)) {
            throw new BizException(ErrorCode.BAD_FORMAT,
                    "eventType 必须是 " + String.join("/", EVENT_TYPES));
        }
        if (e.sessionId() == null || e.sessionId().isBlank()) {
            throw new BizException(ErrorCode.BAD_PARAM, "sessionId 不能为空");
        }
        if (e.sessionId().length() > MAX_FIELD_LEN) {
            throw new BizException(ErrorCode.BAD_FORMAT, "sessionId 长度不能超过 " + MAX_FIELD_LEN);
        }
        if (e.itemId() == null || e.itemId().isBlank()) {
            throw new BizException(ErrorCode.BAD_PARAM, "itemId 不能为空");
        }
        if (e.itemId().length() > MAX_FIELD_LEN) {
            throw new BizException(ErrorCode.BAD_FORMAT, "itemId 长度不能超过 " + MAX_FIELD_LEN);
        }
        if (e.stayMs() != null && e.stayMs() < 0) {
            throw new BizException(ErrorCode.BAD_FORMAT, "stayMs 不能为负数");
        }
    }

    /**
     * 发送单条消息：同步异常 catch + 异步失败 whenComplete 双兜底，
     * 任何失败只记 ERROR 日志、绝不向上抛——埋点失败静默（老师原话）。
     */
    private void sendQuietly(TrackEvent e, long serverTs, Long loginUserId) {
        try {
            String json = objectMapper.writeValueAsString(toMessage(e, serverTs, loginUserId));
            kafkaTemplate.send(TOPIC, e.sessionId(), json)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            // 异步发送失败（broker 不可用/超时）：静默，记 ERROR 供排查
                            log.error("[埋点] Kafka 异步发送失败（已静默，不影响 202 响应）：sessionId={} {}",
                                    e.sessionId(), ex.getMessage());
                        }
                    });
        } catch (Exception ex) {
            // 同步异常（序列化失败/元数据获取失败）：静默，记 ERROR
            log.error("[埋点] Kafka 发送异常（已静默，不影响 202 响应）：sessionId={} {}",
                    e.sessionId(), ex.getMessage());
        }
    }

    /**
     * camelCase（前端契约）→ snake_case（Flink 契约）转换收口。
     * Flink EventParser 只读 event_type/session_id/item_id/stay_ms，
     * 其余字段（client_ts/server_ts/user_id/item_type）透传备用，Flink 未知字段自动忽略。
     */
    private Map<String, Object> toMessage(TrackEvent e, long serverTs, Long loginUserId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("event_type", e.eventType().trim().toUpperCase());
        m.put("session_id", e.sessionId());
        m.put("item_id", e.itemId());
        if (e.itemType() != null && !e.itemType().isBlank()) {
            m.put("item_type", e.itemType());
        }
        if (e.stayMs() != null) {
            m.put("stay_ms", e.stayMs());  // STAY 事件权重=停留分钟×2（Flink 端换算）
        }
        // 登录态以服务端 Sa-Token 为准（前端 userId 仅参考值，不可信）
        Long uid = loginUserId != null ? loginUserId : e.userId();
        if (uid != null) {
            m.put("user_id", uid);
        }
        m.put("client_ts", e.ts());      // 客户端参考时间，仅透传
        m.put("server_ts", serverTs);    // 服务端权威时间（入库口径）
        return m;
    }
}
