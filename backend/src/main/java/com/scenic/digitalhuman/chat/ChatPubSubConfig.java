package com.scenic.digitalhuman.chat;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * WS answer 广播的 Redis 订阅容器：把 ChatAnswerSubscriber 挂到广播频道。
 * 每个后端实例（含本机）都订阅，谁持有 WS 会话谁推送（见 ChatAnswerBroadcaster 注释）。
 */
@Configuration
@RequiredArgsConstructor
public class ChatPubSubConfig {

    private final ChatAnswerSubscriber chatAnswerSubscriber;

    @Bean
    public RedisMessageListenerContainer chatAnswerListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(chatAnswerSubscriber, new ChannelTopic(ChatAnswerBroadcaster.CHANNEL));
        return container;
    }
}
