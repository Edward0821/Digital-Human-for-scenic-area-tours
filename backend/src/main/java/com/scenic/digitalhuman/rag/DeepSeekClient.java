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
import java.util.List;
import java.util.Map;

/**
 * DeepSeek 客户端（第十四周 G3 步骤 5）：OpenAI 兼容 /chat/completions，
 * 非流式（课设问答整段返回即可；G4 语音链若做流式再升级 stream:true + SSE）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeepSeekClient {

    private final RagProperties props;
    private final ObjectMapper om;
    private HttpClient http;

    @PostConstruct
    void init() {
        http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * 生成回答：system 立规矩（只依据资料、没有就承认查不到），user 塞资料片段 + 问题。
     * prompt 模板出自组长台账（G1 spike 定案），"资料没有的回答'抱歉我没有查到'"防编造。
     */
    public String generate(String systemPrompt, String userPrompt) {
        RagProperties.Llm cfg = props.getLlm();
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt));
        Map<String, Object> body = Map.of(
                "model", cfg.getModel(),
                "messages", messages,
                "temperature", cfg.getTemperature(),
                "max_tokens", cfg.getMaxTokens(),
                "stream", false);

        try {
            String json = om.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(cfg.getBaseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(cfg.getTimeoutSeconds()))
                    .header("Authorization", "Bearer " + cfg.getApiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                throw new IllegalStateException("LLM HTTP " + resp.statusCode()
                        + "：" + resp.body().substring(0, Math.min(200, resp.body().length())));
            }
            JsonNode root = om.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            if (content.isBlank()) {
                throw new IllegalStateException("LLM 返回空回答：" + truncate(resp.body()));
            }
            return content.trim();
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("LLM 请求失败：" + e.getMessage(), e);
        }
    }

    private static String truncate(String s) {
        return s == null ? "" : s.substring(0, Math.min(200, s.length()));
    }
}
