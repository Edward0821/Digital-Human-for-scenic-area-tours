package com.scenic.digitalhuman.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * answer 广播订阅方：收到 {sessionId, frame} 后尝试本机推送。
 * 本机不持有该 WS 会话（会话在另一实例）时 registry.push 返回 false——静默忽略，
 * 由持有它的实例推送；全部实例都没有（会话已断开）则推送丢失，sync 补拉兜底。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatAnswerSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final ChatSessionRegistry chatSessionRegistry;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            JsonNode node = objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
            String sessionId = node.path("sessionId").asText(null);
            // frame 字段是 JSON 对象（answer 帧）——asText() 对对象节点返回空串（实测 12-21 坑：
            // 推出空帧，前端 JSON.parse 静默吞掉），必须按节点序列化回文本
            JsonNode frameNode = node.path("frame");
            String frame = frameNode.isTextual() ? frameNode.asText() : frameNode.toString();
            if (sessionId == null || frame == null) {
                return;
            }
            boolean pushed = chatSessionRegistry.push(sessionId, frame);
            if (!pushed) {
                log.debug("[WS聊天] 本机无此会话，忽略广播（其他实例推送）：sessionId={}", sessionId);
            }
        } catch (Exception e) {
            log.warn("[WS聊天] answer 广播处理失败：{}", e.getMessage());
        }
    }
}
