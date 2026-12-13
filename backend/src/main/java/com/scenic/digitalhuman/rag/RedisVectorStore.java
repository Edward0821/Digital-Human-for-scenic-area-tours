package com.scenic.digitalhuman.rag;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.Protocol;
import redis.clients.jedis.commands.ProtocolCommand;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Redis 向量库（第十四周 G3 步骤 3/4）：scenic-redis 8.0 自带 RediSearch 模块。
 *
 * Spring Data Redis（Lettuce）没有 RediSearch 原生 API，索引与 KNN 检索全部走
 * Jedis sendCommand 原生命令——spike 踩坑记录：
 * - KNN 查询必须带 DIALECT 2（参数化 $vec 只在方言 2+ 支持）
 * - RETURN n 的 n 必须与后面列出的属性个数一致（多写少写都报语法错）
 * - 向量以 float32 小端字节序存 Hash field（TYPE FLOAT32），与建索引声明一致
 *
 * 幂等口径：ensureIndex 已存在直接跳过（FT.CREATE 重复建报 Index already exists）；
 * 全量重建走 reindex（FT.DROPINDEX + 重建索引 + 重灌全部文档）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisVectorStore implements DisposableBean {

    private final RagProperties props;
    private JedisPool pool;

    @PostConstruct
    void init() {
        RagProperties.Redis cfg = props.getRedis();
        JedisPoolConfig poolConfig = new JedisPoolConfig();
        poolConfig.setMaxTotal(8);
        poolConfig.setMaxIdle(4);
        boolean hasPassword = cfg.getPassword() != null && !cfg.getPassword().isBlank();
        if (hasPassword) {
            pool = new JedisPool(poolConfig, cfg.getHost(), cfg.getPort(), 3000, cfg.getPassword());
        } else {
            pool = new JedisPool(poolConfig, cfg.getHost(), cfg.getPort(), 3000);
        }
        log.info("[RAG] 向量库连接池就绪：{}:{}  index={}  dim={}",
                cfg.getHost(), cfg.getPort(), cfg.getIndex(), cfg.getDim());
    }

    @Override
    public void destroy() {
        if (pool != null) {
            pool.close();
        }
    }

    /** 原生命令名（sendCommand 只收 ProtocolCommand，lambda 直接给 UTF-8 字节名） */
    private static ProtocolCommand cmd(String name) {
        return () -> name.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 确保向量索引存在（幂等）：text/file/source 三个 TEXT 字段 + embedding HNSW 向量字段。
     * HNSW 后跟参数个数 6：TYPE FLOAT32 / DIM {dim} / DISTANCE_METRIC COSINE。
     */
    @SuppressWarnings("unchecked")
    public synchronized boolean ensureIndex() {
        RagProperties.Redis cfg = props.getRedis();
        try (Jedis jedis = pool.getResource()) {
            Object reply = jedis.sendCommand(cmd("FT.CREATE"),
                    b(cfg.getIndex()), b("ON"), b("HASH"), b("PREFIX"), b("1"), b(cfg.getPrefix()),
                    b("SCHEMA"),
                    b("text"), b("TEXT"),
                    b("file"), b("TEXT"),
                    b("source"), b("TEXT"),
                    b("embedding"), b("VECTOR"), b("HNSW"), b("6"),
                    b("TYPE"), b("FLOAT32"), b("DIM"), b(String.valueOf(cfg.getDim())),
                    b("DISTANCE_METRIC"), b("COSINE"));
            log.info("[RAG] 向量索引已创建：{} → {}", cfg.getIndex(), reply);
            return true;
        } catch (Exception e) {
            // "Index already exists" 视为成功（幂等）；其他异常照抛
            if (e.getMessage() != null && e.getMessage().contains("already exists")) {
                return false;
            }
            throw e;
        }
    }

    /** 删除索引（保留文档数据）：全量重建前调用，幂等（索引不存在跳过） */
    public synchronized void dropIndex() {
        RagProperties.Redis cfg = props.getRedis();
        try (Jedis jedis = pool.getResource()) {
            jedis.sendCommand(cmd("FT.DROPINDEX"), b(cfg.getIndex()));
            log.info("[RAG] 索引已删除（文档保留）：{}", cfg.getIndex());
        } catch (Exception e) {
            // 索引不存在 = 首次重建，幂等放行（redis 8.0 实测文案："rag:idx:corpus: no such index"）
            if (e.getMessage() == null || !e.getMessage().contains("no such index")) {
                throw e;
            }
            log.info("[RAG] 索引不存在（首次重建），跳过删除：{}", cfg.getIndex());
        }
    }

    /**
     * 写入/更新一片语料（HSET 覆盖写，天然幂等）。
     * 向量编码：float[] → float32 小端字节流（RediSearch TYPE FLOAT32 要求 little-endian）。
     */
    public void upsert(String id, String text, String file, String source, float[] vec) {
        RagProperties.Redis cfg = props.getRedis();
        byte[] key = b(cfg.getPrefix() + id);
        Map<byte[], byte[]> fields = new LinkedHashMap<>();
        fields.put(b("text"), b(text));
        fields.put(b("file"), b(file));
        fields.put(b("source"), b(source == null ? "" : source));
        fields.put(b("embedding"), encodeVector(vec));
        try (Jedis jedis = pool.getResource()) {
            jedis.hset(key, fields);
        }
    }

    /** KNN 检索：召回 top-k 片段（含相似度分），查询向量维度必须与索引 DIM 一致 */
    public List<Hit> knn(float[] queryVec, int k) {
        RagProperties.Redis cfg = props.getRedis();
        byte[] vecBlob = encodeVector(queryVec);
        // RETURN 4 的 4 必须与 text/file/source/score 四个属性一致（spike 踩坑）
        String query = "*=>[KNN " + k + " @embedding $vec AS score]";
        try (Jedis jedis = pool.getResource()) {
            Object reply = jedis.sendCommand(cmd("FT.SEARCH"),
                    b(cfg.getIndex()), b(query),
                    b("PARAMS"), b("2"), b("vec"), vecBlob,
                    b("SORTBY"), b("score"), b("ASC"),
                    b("RETURN"), b("4"), b("text"), b("file"), b("source"), b("score"),
                    b("DIALECT"), b("2"));
            return parseSearchReply(reply);
        }
    }

    /** FT.INFO 取 num_docs（验收口径：可查向量数） */
    @SuppressWarnings("unchecked")
    public long docCount() {
        RagProperties.Redis cfg = props.getRedis();
        try (Jedis jedis = pool.getResource()) {
            List<Object> info = (List<Object>) jedis.sendCommand(cmd("FT.INFO"), b(cfg.getIndex()));
            for (int i = 0; i < info.size() - 1; i += 2) {
                String key = new String((byte[]) info.get(i), StandardCharsets.UTF_8);
                if (key.equals("num_docs")) {
                    Object v = info.get(i + 1);
                    // redis 8.0 实测：num_docs 是整数回复（Long），老版本是字节串——两种都兼容
                    if (v instanceof Long l) {
                        return l;
                    }
                    if (v instanceof byte[] b) {
                        return Long.parseLong(new String(b, StandardCharsets.UTF_8));
                    }
                    return -1;
                }
            }
            return -1;
        }
    }

    /**
     * 解析 FT.SEARCH 应答。spike 实测（redis 8.0）：带 SORTBY 时格式是
     * [total, id, [f,v,...], id, [f,v,...]] 平铺交替——与不带 SORTBY 的
     * [total, [id,f,v,...], ...] 不同，别按官方文档想当然。score 是余弦距离（0=最相似）。
     */
    private static List<Hit> parseSearchReply(Object reply) {
        List<Hit> hits = new ArrayList<>();
        List<Object> parts = (List<Object>) reply;
        if (parts.size() < 3) {
            return hits;
        }
        for (int i = 1; i + 1 < parts.size(); i += 2) {
            String id = new String((byte[]) parts.get(i), StandardCharsets.UTF_8);
            List<Object> doc = (List<Object>) parts.get(i + 1);
            Map<String, String> fields = new LinkedHashMap<>();
            for (int j = 0; j + 1 < doc.size(); j += 2) {
                fields.put(new String((byte[]) doc.get(j), StandardCharsets.UTF_8),
                        new String((byte[]) doc.get(j + 1), StandardCharsets.UTF_8));
            }
            double distance = fields.containsKey("score") ? Double.parseDouble(fields.get("score")) : 1.0;
            hits.add(new Hit(id, fields.getOrDefault("text", ""),
                    fields.getOrDefault("file", ""), fields.getOrDefault("source", ""), distance));
        }
        return hits;
    }

    /** float[] → float32 小端字节流 */
    private static byte[] encodeVector(float[] vec) {
        ByteBuffer buf = ByteBuffer.allocate(vec.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        buf.asFloatBuffer().put(vec);
        return buf.array();
    }

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** 检索命中：distance 是余弦距离（0 = 完全一致），相似度 = 1 - distance */
    public record Hit(String id, String text, String file, String source, double distance) {
        public double score() {
            return 1.0 - distance;
        }
    }
}
