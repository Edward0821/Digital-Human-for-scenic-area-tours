package com.scenic.digitalhuman.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Embedding 客户端（第十四周 G3 步骤 2）：OpenAI 兼容 /embeddings 端点。
 *
 * 免费额度限速口径：批量 16 条/次 + 429/5xx 指数退避重试（2s→4s→8s，共 3 轮），
 * 重试耗尽抛异常交给调用方决定降级——向量化失败不静默吞掉，否则索引悄悄缺片。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmbeddingClient {

    private final RagProperties props;
    private final ObjectMapper om;
    private HttpClient http;

    @PostConstruct
    void init() {
        http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** 单条向量化（查询侧用） */
    public float[] embedOne(String text) {
        return embedBatch(List.of(text)).get(0);
    }

    /** 批量向量化（重建索引侧用）：input 数组一次请求，返回顺序与输入一致 */
    public List<float[]> embedBatch(List<String> texts) {
        RagProperties.Embedding cfg = props.getEmbedding();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("input", texts);
        return postWithRetry(body, texts.size());
    }

    private List<float[]> postWithRetry(Map<String, Object> body, int expectCount) {
        RagProperties.Embedding cfg = props.getEmbedding();
        long[] backoffs = {2000, 4000, 8000};
        RuntimeException last = null;
        for (int attempt = 0; attempt <= backoffs.length; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(backoffs[attempt - 1]);
                    log.warn("[RAG] embedding 重试第 {} 次（batch={}）", attempt, expectCount);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("embedding 重试被中断", ie);
                }
            }
            try {
                String json = om.writeValueAsString(body);
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(cfg.getBaseUrl() + "/embeddings"))
                        .timeout(Duration.ofSeconds(60))
                        .header("Authorization", "Bearer " + cfg.getApiKey())
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build();
                HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                    last = new IllegalStateException("embedding HTTP " + resp.statusCode()
                            + "：" + truncate(resp.body()));
                    continue;   // 限速/服务端错 → 退避重试
                }
                if (resp.statusCode() != 200) {
                    // 4xx 是请求问题（key 错/模型名错），重试无意义直接抛
                    throw new IllegalStateException("embedding HTTP " + resp.statusCode()
                            + "：" + truncate(resp.body()));
                }
                JsonNode data = om.readTree(resp.body()).path("data");
                List<float[]> out = new ArrayList<>();
                for (JsonNode item : data) {
                    JsonNode arr = item.path("embedding");
                    float[] vec = new float[arr.size()];
                    for (int i = 0; i < arr.size(); i++) {
                        vec[i] = (float) arr.get(i).asDouble();
                    }
                    out.add(vec);
                }
                if (out.size() != expectCount) {
                    throw new IllegalStateException("embedding 返回条数不符：期望 " + expectCount
                            + " 实际 " + out.size());
                }
                return out;
            } catch (java.io.IOException | InterruptedException e) {
                last = new IllegalStateException("embedding 请求失败：" + e.getMessage(), e);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        throw last;
    }

    private static String truncate(String s) {
        return s == null ? "" : s.substring(0, Math.min(200, s.length()));
    }
}
