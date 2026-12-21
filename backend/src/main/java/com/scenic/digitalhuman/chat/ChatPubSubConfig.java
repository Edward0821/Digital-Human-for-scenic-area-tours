package com.scenic.digitalhuman.chat;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * WS answer 广播的 Redis 订阅容器：把 ChatAnswerSubscriber 挂到广播频道。
 * 每个后端实例（含本机）都订阅，谁持有 WS 会话谁推送（见 ChatAnswerBroadcaster 注释）。
 *
 * 启动时机（部署实测 12-21 修）：RedisMessageListenerContainer 是 SmartLifecycle 且
 * 3.5.x 无 setAutoStartup 开关——注册为 bean 就会在 refresh 阶段强连 Redis，
 * 测试环境/Redis 未就绪时整个应用上下文起不来
 * （Failed to start bean 'chatAnswerListenerContainer'，连带 9 个全上下文测试报错），
 * 违反"降级不降摆"口径。故不注册为 bean，改在 ApplicationReadyEvent 手动创建并启动：
 * 启动失败只丢广播推送（sync 补拉兜底），不阻塞应用启动与单测。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class ChatPubSubConfig {

    private final ChatAnswerSubscriber chatAnswerSubscriber;

    private volatile RedisMessageListenerContainer container;

    @EventListener(ApplicationReadyEvent.class)
    public void startChatAnswerListener(ApplicationReadyEvent event) {
        try {
            RedisMessageListenerContainer c = new RedisMessageListenerContainer();
            c.setConnectionFactory(event.getApplicationContext().getBean(RedisConnectionFactory.class));
            c.addMessageListener(chatAnswerSubscriber, new ChannelTopic(ChatAnswerBroadcaster.CHANNEL));
            // 手动创建不走 Spring 生命周期——必须先 afterPropertiesSet() 初始化订阅者，
            // 否则 start 报 "Subscriber not created"（部署实测 12-21 坑）
            c.afterPropertiesSet();
            c.start();
            this.container = c;
            log.info("[WS聊天] answer 广播订阅已启动（channel={}）", ChatAnswerBroadcaster.CHANNEL);
        } catch (Exception e) {
            log.warn("[WS聊天] answer 广播订阅启动失败（Redis 未就绪，推送退化为 sync 补拉兜底）：{}", e.getMessage());
        }
    }

    @EventListener(ContextClosedEvent.class)
    public void stopChatAnswerListener() {
        RedisMessageListenerContainer c = this.container;
        if (c != null && c.isRunning()) {
            c.stop();
        }
    }
}
