package com.scenic.digitalhuman.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scenic.digitalhuman.entity.ScenicSpot;
import com.scenic.digitalhuman.service.SearchService;
import com.scenic.digitalhuman.sync.ScenicSpotBinlogListener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * 景点增量同步消费者（binlog→Kafka→ES 链路第三环）：把 binlog 行变更写入 ES 索引。
 *
 * 与 QA 落库消费者（QaRecordConsumer）的差异：这里不做 Redis 幂等去重——
 * ES 的 PUT /_doc/{id} 天然幂等（同 id 重复写入结果一致），且 DELETE 的 404 也按
 * 已删除幂等处理。消息重投最坏情况是多写一次同值文档，不产生业务副作用。
 *
 * 手动提交 offset 与 QA 消费者同口径：ES 写成功才提交；写失败不提交、交由容器
 * 错误处理器重试，ES 恢复后自动补齐（答辩可讲"至少一次 + 幂等写 = 最终一致"）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.search.sync.binlog-enabled", havingValue = "true")
public class ScenicSpotSyncConsumer {

    private final ObjectMapper objectMapper;
    private final SearchService searchService;

    @KafkaListener(topics = ScenicSpotBinlogListener.TOPIC, groupId = "scenic-spot-es-writer")
    public void onMessage(String message, Acknowledgment ack) {
        JsonNode node;
        try {
            node = objectMapper.readTree(message);
        } catch (Exception e) {
            // 毒丸消息（不会发生：消息由本服务自己生产）：跳过防止阻塞分区
            log.error("[ES增量] 消息解析失败，跳过：{}", e.getMessage());
            ack.acknowledge();
            return;
        }

        try {
            String op = node.path("op").asText();
            if ("DELETE".equals(op)) {
                String id = node.path("id").asText();
                searchService.deleteById(id);
                log.info("[ES增量] DELETE id={} 完成", id);
            } else {
                ScenicSpot spot = objectMapper.treeToValue(node.path("doc"), ScenicSpot.class);
                searchService.indexOne(spot);
                log.info("[ES增量] {} id={} name={} 完成", op, spot.getId(), spot.getName());
            }
            ack.acknowledge();
        } catch (Exception e) {
            // ES 暂时不可用：不提交 offset，错误处理器按退避重试，恢复后自动补写
            log.error("[ES增量] 处理失败，等待重投：{}", e.getMessage());
            throw new IllegalStateException("ES 增量写失败", e);
        }
    }
}
