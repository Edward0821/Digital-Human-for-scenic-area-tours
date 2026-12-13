package com.scenic.digitalhuman.rag;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * RAG 编排服务（第十四周 G3）：检索增强问答的六步管线在本类收口——
 * 问题向量化 → Redis KNN 召回 top-k → 相似度过滤 → 拼 prompt → DeepSeek 生成 → 带出处返回。
 *
 * 降级链（答辩必讲）：
 * - key 未配置 / enabled=false → isReady()=false，QaService 走关键词 STUB
 * - 检索为空或最高分低于 min-score → 不调 LLM 直接兜底话术（省额度且防编造）
 * - 向量化/生成抛异常 → QaService catch 后回退 STUB——RAG 挂了问答不断
 *
 * 出处透明：sources 带文件名与来源 URL，管理员试问口 /admin/rag/try 可看——
 * "有据可查"是 RAG 相对黑盒大模型的答辩核心卖点。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private final RagProperties props;
    private final RedisVectorStore store;
    private final EmbeddingClient embeddingClient;
    private final DeepSeekClient llmClient;
    private final ObjectMapper om;

    /** system prompt（台账定稿模板）：仅依据资料、没有就承认、中文简洁 */
    static final String SYSTEM_PROMPT =
            "你是乐山大佛景区的导览数字人，只依据下面的资料回答游客问题。"
                    + "资料中没有的信息一律不要编造，回答\"抱歉，我没有查到相关资料\"。"
                    + "用中文口语化回答，简洁准确，不超过 150 字，不要复述资料编号。";

    /** RAG 就绪判定：开关开 + 两把 key 都配了——缺一个就走 STUB */
    public boolean isReady() {
        return props.isEnabled()
                && props.getEmbedding().getApiKey() != null && !props.getEmbedding().getApiKey().isBlank()
                && props.getLlm().getApiKey() != null && !props.getLlm().getApiKey().isBlank();
    }

    /** 问答结果：answer 给游客，sources 给管理员审计（前端契约不变，sources 不出 QA-1） */
    public record RagAnswer(String answer, List<Map<String, Object>> sources, boolean grounded) {
    }

    /**
     * 检索增强问答主入口。grounded=false 表示"语料没有"（未过相似度门槛），
     * 直接兜底话术返回，不浪费 LLM 额度。
     */
    public RagAnswer answer(String question) {
        // 1. 问题向量化
        float[] queryVec = embeddingClient.embedOne(question);

        // 2. KNN 召回 top-k（步骤 4）
        List<RedisVectorStore.Hit> hits = store.knn(queryVec, props.getTopK());

        // 3. 相似度过滤（1 - 余弦距离）：全低于门槛 = 语料没有，直接兜底
        List<RedisVectorStore.Hit> grounded = new ArrayList<>();
        for (RedisVectorStore.Hit hit : hits) {
            if (hit.score() >= props.getMinScore()) {
                grounded.add(hit);
            }
        }
        if (grounded.isEmpty()) {
            log.info("[RAG] 语料无命中（top1 分数 {} 低于门槛 {}）→ 兜底话术",
                    hits.isEmpty() ? "无" : String.format("%.3f", hits.get(0).score()),
                    props.getMinScore());
            return new RagAnswer("您好，我是景区数字人导游！这个问题我还在学习中，"
                    + "您可以问我门票价格、开放时间、交通指引、游玩路线等问题；"
                    + "也可以到游客中心咨询人工服务台。", List.of(), false);
        }

        // 4. 拼 prompt：编号片段 + 出处，答案要求有据可查
        StringBuilder ctx = new StringBuilder("资料片段：\n");
        List<Map<String, Object>> sources = new ArrayList<>();
        for (int i = 0; i < grounded.size(); i++) {
            RedisVectorStore.Hit h = grounded.get(i);
            ctx.append("[").append(i + 1).append("] （").append(h.file()).append("）")
                    .append(h.text()).append("\n\n");
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("file", h.file());
            s.put("source", h.source());
            s.put("score", String.format("%.3f", h.score()));
            sources.add(s);
        }
        ctx.append("游客问题：").append(question);

        // 5. LLM 生成
        String answer = llmClient.generate(SYSTEM_PROMPT, ctx.toString());
        return new RagAnswer(answer, sources, true);
    }

    /**
     * 全量重建索引（管理员口触发）：删索引 → 建索引 → 分片批量向量化 → 灌库。
     * 语料来自 classpath:rag/chunks.json（tools/rag/build_chunks.py 的产物，构建期带入）。
     */
    public Map<String, Object> reindex() {
        if (!isReady()) {
            throw new IllegalStateException("RAG 未就绪：app.rag 的 embedding/llm api-key 未配置");
        }
        List<Map<String, Object>> chunks;
        try {
            chunks = om.readValue(
                    new ClassPathResource("rag/chunks.json").getInputStream(),
                    new TypeReference<>() {
                    });
        } catch (Exception e) {
            throw new IllegalStateException("读取 classpath:rag/chunks.json 失败：" + e.getMessage(), e);
        }

        store.dropIndex();
        store.ensureIndex();

        int batchSize = props.getEmbedding().getBatchSize();
        int done = 0;
        for (int start = 0; start < chunks.size(); start += batchSize) {
            List<Map<String, Object>> batch = chunks.subList(start, Math.min(start + batchSize, chunks.size()));
            List<String> texts = batch.stream().map(c -> (String) c.get("text")).toList();
            List<float[]> vecs = embeddingClient.embedBatch(texts);
            for (int i = 0; i < batch.size(); i++) {
                Map<String, Object> c = batch.get(i);
                store.upsert((String) c.get("id"), (String) c.get("text"),
                        (String) c.get("file"), (String) c.get("source"), vecs.get(i));
            }
            done += batch.size();
            log.info("[RAG] 重建进度 {}/{}", done, chunks.size());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("chunks", chunks.size());
        result.put("indexed", store.docCount());
        result.put("dim", props.getRedis().getDim());
        return result;
    }

    /** 管理口状态：索引文档数 + 就绪标志 + 关键配置回显（key 不回显） */
    public Map<String, Object> status() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("ready", isReady());
        s.put("enabled", props.isEnabled());
        s.put("index", props.getRedis().getIndex());
        s.put("dim", props.getRedis().getDim());
        s.put("embeddingModel", props.getEmbedding().getModel());
        s.put("llmModel", props.getLlm().getModel());
        s.put("topK", props.getTopK());
        s.put("minScore", props.getMinScore());
        try {
            s.put("indexedDocs", store.docCount());
        } catch (Exception e) {
            s.put("indexedDocs", "unavailable: " + e.getMessage());
        }
        return s;
    }
}
