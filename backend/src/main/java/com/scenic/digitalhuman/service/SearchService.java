package com.scenic.digitalhuman.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scenic.digitalhuman.entity.ScenicSpot;
import com.scenic.digitalhuman.mapper.ScenicSpotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 全文搜索服务（第十三周任务：ES + IK 分词 + 数据同步）。
 * 用 Spring RestClient 直调 ES REST API——DSL JSON 与 Kibana Dev Tools 演示脚本一一对应，
 * 答辩可对着请求体讲：bool.should 多字段权重 → 倒排索引查词取号 → BM25 评分 → highlight 切片。
 *
 * 索引设计（createIndex，与课程分享 load_es.py 同款口径）：
 * - name/intro/history/culture：text，ik_max_word 索引（求全）/ ik_smart 查询（求收敛）
 * - name 另挂 keyword 子字段 raw（排序/聚合用，text 分词字段不能排序）
 * - 副本数 0：单节点副本没地方放，集群会永远 yellow
 *
 * 数据同步：syncAll() 全量灌 scenic_spot（删索引重建，幂等）；
 * binlog→Kafka→ES 增量链路见 sync 包（BinlogSyncConfig/ScenicSpotBinlogListener）+ kafka 包（ScenicSpotSyncConsumer）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SearchService {

    public static final String INDEX = "scenic_spot";

    private final RestClient esRestClient;
    private final ObjectMapper objectMapper;
    private final ScenicSpotMapper scenicSpotMapper;

    /** 全文检索（SEARCH-1）：bool.should 多字段权重 + fuzziness 错字容错 + em 高亮 + 分页 */
    public Map<String, Object> search(String q, int page, int size) {
        ObjectNode query = objectMapper.createObjectNode();
        ObjectNode boolNode = query.putObject("bool");
        ArrayNode should = boolNode.putArray("should");
        should.addObject().putObject("match")
                .putObject("name").put("query", q).put("boost", 5).put("fuzziness", "AUTO");
        should.addObject().putObject("match").putObject("intro").put("query", q);
        should.addObject().putObject("match").putObject("history").put("query", q);
        should.addObject().putObject("match").putObject("culture").put("query", q);
        boolNode.put("minimum_should_match", 1);

        ObjectNode highlight = objectMapper.createObjectNode();   // 高亮与 query 平级，挂 body（错挂进 query 会 400 malformed）
        highlight.putArray("pre_tags").add("<em>");
        highlight.putArray("post_tags").add("</em>");
        // ⚠️ Jackson putObject 是覆盖语义：连续 highlight.putObject("fields") 会丢掉前面的字段——
        // fields 必须取一次引用再逐个 putObject（本 bug 曾导致 name/intro 高亮全部失效，只剩 culture）
        ObjectNode hlFields = highlight.putObject("fields");
        hlFields.putObject("name").put("number_of_fragments", 0);
        hlFields.putObject("intro").put("fragment_size", 60).put("number_of_fragments", 1);
        hlFields.putObject("history").put("fragment_size", 60).put("number_of_fragments", 1);
        hlFields.putObject("culture").put("fragment_size", 60).put("number_of_fragments", 1);

        ObjectNode body = objectMapper.createObjectNode();
        body.put("from", (page - 1) * size);
        body.put("size", size);
        body.set("query", query);
        body.set("highlight", highlight);
        body.putObject("_source").putArray("excludes").add("image_url").add("coordinates");

        JsonNode resp = post("/" + INDEX + "/_search", body);
        List<Map<String, Object>> list = new ArrayList<>();
        for (JsonNode hit : resp.path("hits").path("hits")) {
            JsonNode src = hit.path("_source");
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", hit.path("_id").asText());
            row.put("name", src.path("name").asText());
            row.put("intro", src.path("intro").asText());
            JsonNode hl = hit.path("highlight");
            row.put("highlight_name", hl.path("name").isEmpty()
                    ? src.path("name").asText() : hl.path("name").get(0).asText());
            // 高亮取第一个命中文本字段的切片；全部未命中（如纯容错命中）用原文
            JsonNode fragments = hl.path("intro").isEmpty() ? hl.path("history") : hl.path("intro");
            fragments = fragments.isEmpty() ? hl.path("culture") : fragments;
            row.put("highlight", fragments.isEmpty() ? src.path("intro").asText() : fragments.get(0).asText());
            row.put("score", hit.path("_score").asDouble());
            list.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", resp.path("hits").path("total").path("value").asInt());
        result.put("list", list);
        return result;
    }

    /** 下拉联想（SEARCH-2）：name 模糊匹配含错字容错，前 10 候选名 */
    public List<String> suggest(String q) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("size", 10);
        body.putObject("_source").putArray("includes").add("name");
        body.putObject("query").putObject("match")
                .putObject("name").put("query", q).put("fuzziness", "AUTO");
        JsonNode resp = post("/" + INDEX + "/_search", body);
        List<String> names = new ArrayList<>();
        for (JsonNode hit : resp.path("hits").path("hits")) {
            String name = hit.path("_source").path("name").asText();
            if (!name.isBlank() && !names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * 全量同步：删索引重建（mapping 幂等锚点）→ scenic_spot 全表 _bulk → refresh。
     * 与增量链路（binlog→Kafka→ES）互补：全量管初始化/兜底修复，增量管实时变更。
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> syncAll() {
        // 1. 删旧索引（404=首次同步正常路径）
        try {
            esRestClient.delete().uri("/" + INDEX).retrieve().toBodilessEntity();
        } catch (Exception ignore) {
            log.info("[ES同步] 索引不存在（首次同步），直接创建");
        }
        // 2. 建索引 + mapping（ik 双分词器 + keyword 子字段 + 副本 0）——同样 UTF-8 byte[] 防中文问号
        ObjectNode settings = objectMapper.createObjectNode();
        settings.put("number_of_shards", 1);
        settings.put("number_of_replicas", 0);
        ObjectNode analyzers = settings.putObject("analysis").putObject("analyzer");
        analyzers.putObject("ik_index_analyzer").put("tokenizer", "ik_max_word");
        analyzers.putObject("ik_search_analyzer").put("tokenizer", "ik_smart");
        ObjectNode props = objectMapper.createObjectNode();
        props.putObject("name").put("type", "text")
                .putObject("fields").putObject("raw").put("type", "keyword");
        setIkText(props, "intro");
        setIkText(props, "history");
        setIkText(props, "culture");
        props.putObject("image_url").put("type", "keyword").put("index", false);
        props.putObject("coordinates").put("type", "keyword").put("index", false);
        props.putObject("created_at").put("type", "keyword").put("index", false);
        ObjectNode mappings = objectMapper.createObjectNode();
        mappings.set("settings", settings);
        mappings.set("mappings", objectMapper.createObjectNode().set("properties", props));
        esRestClient.put().uri("/" + INDEX)
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(mappings.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .retrieve().toBodilessEntity();

        // 3. 全表 → _bulk（NDJSON：meta 行 + doc 行交替）
        List<ScenicSpot> all = scenicSpotMapper.selectList(null);
        if (all.isEmpty()) {
            return Map.of("synced", 0);
        }
        StringBuilder ndjson = new StringBuilder();
        for (ScenicSpot spot : all) {
            ndjson.append("{\"index\":{\"_index\":\"").append(INDEX)
                    .append("\",\"_id\":\"").append(spot.getId()).append("\"}}\n");
            try {
                ndjson.append(objectMapper.writeValueAsString(spot)).append('\n');
            } catch (Exception e) {
                log.warn("[ES同步] 序列化跳过 id={}", spot.getId(), e);
            }
        }
        JsonNode bulkResp = post("/_bulk?refresh=wait_for", ndjson.toString(), true);
        boolean errors = bulkResp.path("errors").asBoolean(false);
        if (errors) {
            log.error("[ES同步] 部分文档写入失败，检查 bulk 响应 items");
        }
        log.info("[ES同步] 全量同步完成：{} 条景点入索引 {}", all.size(), INDEX);
        return Map.of("synced", all.size());
    }

    /** 单条写入（binlog→Kafka→ES 增量链路终点）：PUT /scenic_spot/_doc/{id}，doc 结构与全量同步一致（天然幂等） */
    public Map<String, Object> indexOne(ScenicSpot spot) throws Exception {
        byte[] doc = objectMapper.writeValueAsString(spot).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        esRestClient.put().uri("/" + INDEX + "/_doc/" + spot.getId())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(doc)
                .retrieve().toBodilessEntity();
        return Map.of("indexed", spot.getId());
    }

    /** 单条删除（binlog DELETE 事件）：DELETE /scenic_spot/_doc/{id}；404 视为已删除（幂等） */
    public Map<String, Object> deleteById(String id) {
        try {
            esRestClient.delete().uri("/" + INDEX + "/_doc/" + id)
                    .retrieve().toBodilessEntity();
        } catch (org.springframework.web.client.HttpClientErrorException.NotFound e) {
            log.info("[ES增量] 删除 id={}：文档不存在（幂等命中）", id);
        }
        return Map.of("deleted", id);
    }

    private void setIkText(com.fasterxml.jackson.databind.node.ObjectNode props, String field) {
        ObjectNode f = props.putObject(field).put("type", "text");
        f.put("analyzer", "ik_index_analyzer");
        f.put("search_analyzer", "ik_search_analyzer");
    }

    /** POST JSON → 解析响应（普通请求体） */
    private JsonNode post(String path, ObjectNode body) {
        return post(path, body.toString(), false);
    }

    private JsonNode post(String path, String rawBody, boolean ndjson) {
        // 必须发 UTF-8 byte[]：Spring 对 String body 默认按 ISO-8859-1 编码，中文会变成问号
        byte[] payload = rawBody.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String resp = esRestClient.post()
                .uri(path)
                .contentType(ndjson
                        ? org.springframework.http.MediaType.parseMediaType("application/x-ndjson")
                        : org.springframework.http.MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);
        try {
            return objectMapper.readTree(resp == null ? "{}" : resp);
        } catch (Exception e) {
            log.error("[ES] 响应解析失败：{}", path, e);
            return objectMapper.createObjectNode();
        }
    }
}
