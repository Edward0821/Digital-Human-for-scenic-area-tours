package com.scenic.digitalhuman.chat;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * answer 帧跨实例广播（部署实测 12-21 补：双实例负载均衡下的 WS 推送修复）。
 *
 * 问题：WS 会话注册在「受理该请求的实例」内存里（ChatSessionRegistry 是本机 Map），
 * 而 answer 帧由 Kafka 消费者实例落库后推送——双实例下两个角色常不在同一台，
 * 消费者实例查不到对方实例的会话 → 每条都是"推送未达"，用户只能刷新靠 sync 补拉。
 *
 * 方案：Redis pub/sub 广播（channel = scenic:chat:answer），所有实例订阅；
 * 消息体 {sessionId, frame}，谁本机持有该会话谁推，其余实例忽略。
 * 单实例部署行为不变（本实例订阅者收到后照常推送）；pub/sub 是即发即弃，
 * 全员不在线时推送丢失——sync 补拉兜底口径不变（PPT P12 推是加速拉是兜底）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatAnswerBroadcaster {

    public static final String CHANNEL = "scenic:chat:answer";

    private final StringRedisTemplate redis;

    /** 广播一帧 answer（frame 为已序列化的 answer 帧 JSON 文本） */
    public void broadcast(String sessionId, String frame) {
        try {
            String payload = String.format("{\"sessionId\":\"%s\",\"frame\":%s}",
                    sessionId, frame);
            redis.convertAndSend(CHANNEL, payload);
        } catch (Exception e) {
            log.warn("[WS聊天] answer 广播失败（sync 兜底）：sessionId={} {}",
                    sessionId, e.getMessage());
        }
    }
}
