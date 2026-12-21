package com.scenic.digitalhuman.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.shyiko.mysql.binlog.BinaryLogClient;
import com.github.shyiko.mysql.binlog.event.DeleteRowsEventData;
import com.github.shyiko.mysql.binlog.event.Event;
import com.github.shyiko.mysql.binlog.event.EventData;
import com.github.shyiko.mysql.binlog.event.EventType;
import com.github.shyiko.mysql.binlog.event.TableMapEventData;
import com.github.shyiko.mysql.binlog.event.UpdateRowsEventData;
import com.github.shyiko.mysql.binlog.event.WriteRowsEventData;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * scenic_spot 表 binlog 行事件监听器（第十三周：binlog→Kafka→ES 增量同步链路第一环）。
 *
 * 原理：本服务伪装成 MySQL 从库（server_id 18401）订阅 ROW 格式 binlog——主库的
 * INSERT/UPDATE/DELETE 都会以行事件广播给所有从库，从库各拿各的，互不影响。
 *
 * 事件过滤链：TABLE_MAP（tableId→表名映射，InnoDB 行事件只带 tableId 不带表名）
 * → 只认 scenic_tour.scenic_spot → 行值转 doc JSON → 发 Kafka topic
 * （key=景点 id，同景点事件进同一分区保序）。
 *
 * 列序硬编码 = 02_tables.sql 的 scenic_spot 列顺序（binlog ROW 事件只带列值不带列名，
 * binlog_row_metadata=MINIMAL 时拿不到列名，表结构变更需同步改这里）：
 * 0:id 1:name 2:intro 3:history 4:culture 5:image_url 6:coordinates 7:created_at
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScenicSpotBinlogListener implements BinaryLogClient.EventListener {

    /** 增量同步 topic（consumer 侧 ScenicSpotSyncConsumer 引用同名常量） */
    public static final String TOPIC = "scenic-spot-sync";

    private static final String DATABASE = "scenic_tour";
    private static final String TABLE = "scenic_spot";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    /** tableId → db.table（TABLE_MAP 事件缓存；服务重启后从首个 binlog 事件重建） */
    private final Map<Long, String> tableMap = new ConcurrentHashMap<>();

    @Override
    public void onEvent(Event event) {
        try {
            // shyiko 0.21：事件类型在 header 里（Event 自身不带 getType）
            EventType type = event.getHeader().getEventType();
            switch (type) {
                case TABLE_MAP -> cacheTableMap(event.getData());
                case WRITE_ROWS, EXT_WRITE_ROWS -> upsert(event.getData(), "INSERT");
                case UPDATE_ROWS, EXT_UPDATE_ROWS -> update(event.getData());
                case DELETE_ROWS, EXT_DELETE_ROWS -> delete(event.getData());
                default -> { }
            }
        } catch (Exception e) {
            // 单事件解析失败不影响后续事件（断点续传由 binlog 位点保证，全量同步兜底）
            log.error("[binlog同步] 事件处理异常：{}", event.getHeader().getEventType(), e);
        }
    }

    private void cacheTableMap(EventData data) {
        if (data instanceof TableMapEventData d) {
            tableMap.put(d.getTableId(), d.getDatabase() + "." + d.getTable());
        }
    }

    private boolean isScenicSpot(Long tableId) {
        return (DATABASE + "." + TABLE).equals(tableMap.get(tableId));
    }

    /** INSERT/UPDATE：after-image 即最新行值，转 doc 发 Kafka */
    private void upsert(EventData data, String op) throws Exception {
        if (data instanceof WriteRowsEventData d && isScenicSpot(d.getTableId())) {
            for (Serializable[] row : d.getRows()) {
                publish(op, d.getTableId(), row);
            }
        }
    }

    /** UPDATE：rows 是 before/after 成对出现，取 after-image */
    private void update(EventData data) throws Exception {
        if (data instanceof UpdateRowsEventData d && isScenicSpot(d.getTableId())) {
            for (Map.Entry<Serializable[], Serializable[]> pair : d.getRows()) {
                publish("UPDATE", d.getTableId(), pair.getValue());
            }
        }
    }

    /** DELETE：before-image 里至少有主键 id */
    private void delete(EventData data) throws Exception {
        if (data instanceof DeleteRowsEventData d && isScenicSpot(d.getTableId())) {
            for (Serializable[] row : d.getRows()) {
                long id = ((Number) row[0]).longValue();
                kafkaTemplate.send(TOPIC, String.valueOf(id),
                        objectMapper.writeValueAsString(Map.of("op", "DELETE", "id", id)));
                log.info("[binlog同步] DELETE id={} 已发 Kafka", id);
            }
        }
    }

    private void publish(String op, Long tableId, Serializable[] row) throws Exception {
        long id = ((Number) row[0]).longValue();
        String json = objectMapper.writeValueAsString(Map.of("op", op, "doc", toDoc(row)));
        kafkaTemplate.send(TOPIC, String.valueOf(id), json).whenComplete((r, ex) -> {
            if (ex != null) {
                // 发送失败记日志：该条变更丢给全量同步兜底（admin/search/sync 重灌即可）
                log.error("[binlog同步] Kafka 发送失败 op={} id={}：{}", op, id, ex.getMessage());
            } else {
                log.info("[binlog同步] {} id={} name={} 已入 Kafka", op, id, row[1]);
            }
        });
    }

    /** 行值数组 → 前端/ES 通用 doc（camelCase，与 ScenicSpot 实体 JSON 同构） */
    private Map<String, Object> toDoc(Serializable[] row) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("id", ((Number) row[0]).longValue());
        doc.put("name", asText(row[1]));
        doc.put("intro", asText(row[2]));
        doc.put("history", asText(row[3]));
        doc.put("culture", asText(row[4]));
        doc.put("imageUrl", asText(row[5]));
        doc.put("coordinates", asText(row[6]));
        doc.put("createdAt", asTimestamp(row[7]));
        return doc;
    }

    /** TEXT/VARCHAR：utf8mb4 下连接器给 String，二进制兼容场景给 byte[] */
    private String asText(Serializable v) {
        if (v == null) return null;
        return v instanceof byte[] b ? new String(b, java.nio.charset.StandardCharsets.UTF_8) : v.toString();
    }

    /** DATETIME/TIMESTAMP：连接器给 java.sql.Timestamp（Date 子类）或 epoch 毫秒 Long，0.21 未必给 LocalDateTime */
    private String asTimestamp(Serializable v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime t) return t.toString();
        if (v instanceof java.util.Date d) {
            return d.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString();
        }
        if (v instanceof Long ms) return java.time.Instant.ofEpochMilli(ms).toString();
        return v.toString();
    }
}
