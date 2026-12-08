package com.scenic.digitalhuman.rag;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * RAG 管线配置（app.rag.*，第十四周 G3）。
 *
 * key 未配置（空串）时 RagService.isReady() = false，问答自动降级回
 * QaService 的关键词 STUB——空 key 不挡启动、不挡测试，'即插即用'。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.rag")
public class RagProperties {

    /** 总开关：false 直接走 STUB（JUnit/无外网环境的降级开关） */
    private boolean enabled = true;

    /** KNN 召回片段数 */
    private int topK = 4;

    /** 相似度下限（1 - 余弦距离）：最高分片都低于此值视为"语料没有"，直接兜底话术不调 LLM */
    private double minScore = 0.35;

    private final Redis redis = new Redis();
    private final Embedding embedding = new Embedding();
    private final Llm llm = new Llm();

    @Data
    public static class Redis {
        /** 向量库独立于 spring.data.redis：RAG 用 scenic-redis 容器（8.0 带 RediSearch），
         *  本机 6379 是禅道 Redis 无 search 模块——两个 Redis 各司其职 */
        private String host = "localhost";
        private int port = 6380;
        private String password = "";
        private String index = "rag:idx:corpus";
        private String prefix = "rag:doc:";
        /** 必须与 embedding 模型输出维度一致（Qwen3-Embedding-0.6B 默认 1024） */
        private int dim = 1024;
    }

    @Data
    public static class Embedding {
        /** OpenAI 兼容 /embeddings 端点（硅基流动）；换阿里百炼改 base-url 即可 */
        private String baseUrl = "https://api.siliconflow.cn/v1";
        private String apiKey = "";
        private String model = "Qwen/Qwen3-Embedding-0.6B";
        /** 批量上限：免费额度限速，超批量失败自动退避重试 */
        private int batchSize = 16;
    }

    @Data
    public static class Llm {
        /** OpenAI 兼容 /chat/completions 端点（DeepSeek） */
        private String baseUrl = "https://api.deepseek.com/v1";
        private String apiKey = "";
        private String model = "deepseek-chat";
        /** 事实型问答低温防编造 */
        private double temperature = 0.3;
        private int maxTokens = 512;
        private int timeoutSeconds = 30;
    }
}
