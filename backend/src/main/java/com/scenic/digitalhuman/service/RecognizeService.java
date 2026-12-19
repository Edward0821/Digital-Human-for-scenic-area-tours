package com.scenic.digitalhuman.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.entity.ScenicSpot;
import com.scenic.digitalhuman.mapper.ScenicSpotMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 识景服务（第十五周追加任务 D）：拍照/上传景点照片 → 多模态大模型识别 → 与景点库对账。
 *
 * 链路：multipart 图片（类型/大小校验复用 FILE 口径）→ 硅基流动多模态模型
 * （Qwen2.5-VL，OpenAI 兼容 /chat/completions 传 image_url——与 DeepSeekClient 同款调用模式）→
 * 强制 JSON 出参 {spot_name, confidence, reason} → **与 scenic_spot 表对账**：
 * 命中库内景点返回 spot_id 与详情，未命中如实"未能识别"——防编造口径与 RAG 一致。
 *
 * 安全：API Key 走 RECOGNIZE_API_KEY 环境变量 / application-local.yml，不入库；
 * key 未配置时抛明确业务错误（不挡启动，主链路问答不受影响）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecognizeService {

    /** 图片类型白名单（与 FILE 模块口径一致） */
    private static final Set<String> ALLOWED_EXT = Set.of("jpg", "jpeg", "png", "webp");
    private static final long MAX_SIZE = 10L * 1024 * 1024; // 10MB，与 spring.servlet.multipart 上限一致
    /** 置信度门槛：模型自评低于此值按"未能识别"处理（防硬凑） */
    private static final double CONFIDENCE_THRESHOLD = 0.3;

    private final ObjectMapper om;
    private final ScenicSpotMapper spotMapper;

    @Value("${app.recognize.base-url:https://api.siliconflow.cn/v1}")
    private String baseUrl;
    @Value("${app.recognize.api-key:}")
    private String apiKey;
    @Value("${app.recognize.model:Qwen/Qwen2.5-VL-32B-Instruct}")
    private String model;
    @Value("${app.recognize.timeout-seconds:30}")
    private int timeoutSeconds;

    private HttpClient http;

    @PostConstruct
    void init() {
        http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** 识景主流程：校验 → 多模态识别 → 对账 → 结构化结果 */
    public Map<String, Object> recognize(MultipartFile file) {
        validate(file);
        if (apiKey == null || apiKey.isBlank()) {
            throw new BizException(ErrorCode.SYSTEM_ERROR,
                    "识景服务未配置 API Key：在 application-local.yml 配 RECOGNIZE_API_KEY（硅基流动申请，不入库）");
        }

        // 1. 多模态调用：data URI 直传（免对象存储依赖；图片 ≤10MB 在 64KB 之外的 HTTP 体量可接受）
        byte[] bytes;
        try {
            bytes = file.getResource().getContentAsByteArray();
        } catch (java.io.IOException e) {
            throw new BizException(ErrorCode.BAD_PARAM, "图片读取失败：" + e.getMessage());
        }
        String dataUri = "data:" + contentTypeOf(file) + ";base64,"
                + Base64.getEncoder().encodeToString(bytes);
        String content = callVlm(dataUri);

        // 2. 解析模型 JSON（容错：剥 ```json 围栏，截取首个 { 到末个 }）
        Map<String, Object> parsed = parseModelJson(content);
        String spotName = String.valueOf(parsed.getOrDefault("spot_name", "")).trim();
        double confidence = toConfidence(parsed.get("confidence"));
        String reason = String.valueOf(parsed.getOrDefault("reason", "")).trim();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("spot_name", spotName);
        out.put("confidence", confidence);
        out.put("reason", reason);

        // 3. 模型自评不达标或没给出名字 → 如实"未能识别"（不硬凑）
        if (spotName.isEmpty() || confidence < CONFIDENCE_THRESHOLD) {
            out.put("recognized", false);
            out.put("reason", spotName.isEmpty()
                    ? "未能识别出景点（" + (reason.isEmpty() ? "照片特征不足" : reason) + "）"
                    : reason);
            return out;
        }

        // 4. 与景点库对账：精确匹配优先，其次包含匹配——命中给详情，未命中如实说库内没有
        ScenicSpot hit = matchSpot(spotName);
        if (hit == null) {
            out.put("recognized", false);
            out.put("reason", "识别结果「" + spotName + "」不在本景点库中，" + reason);
            return out;
        }
        out.put("recognized", true);
        Map<String, Object> spot = new LinkedHashMap<>();
        spot.put("spot_id", String.valueOf(hit.getId())); // String 防 2^53（与 SPOT-1 口径一致）
        spot.put("name", hit.getName());
        spot.put("intro", hit.getIntro());
        spot.put("image_url", hit.getImageUrl());
        out.put("spot", spot);
        return out;
    }

    // ---- 校验（类型/大小，复用 FILE 模块口径） ----
    private void validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(ErrorCode.BAD_PARAM, "请先选择要识别的图片");
        }
        if (file.getSize() > MAX_SIZE) {
            throw new BizException(ErrorCode.BAD_PARAM, "图片不能超过 10MB");
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1);
        if (!ALLOWED_EXT.contains(ext)) {
            throw new BizException(ErrorCode.BAD_PARAM, "仅支持 jpg/jpeg/png/webp 图片");
        }
    }

    private String contentTypeOf(MultipartFile file) {
        String n = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }

    // ---- 硅基流动多模态调用（OpenAI 兼容：content 为 text + image_url 数组） ----
    private String callVlm(String dataUri) {
        try {
            String userText = "这是游客在乐山大佛景区拍的照片。判断照片里是哪个景点，"
                    + "只返回一个 JSON 对象，不要任何其他文字："
                    + "{\"spot_name\":\"景点名（不确定就给空字符串）\",\"confidence\":0到1的小数,"
                    + "\"reason\":\"判断依据一句话\"}。"
                    + "乐山大佛景区的景点包括：乐山大佛、凌云寺、乌尤寺、麻浩崖墓、灵宝塔等；"
                    + "不确定的不要硬猜。";
            Map<String, Object> body = Map.of(
                    "model", model,
                    "messages", List.of(Map.of(
                            "role", "user",
                            "content", List.of(
                                    Map.of("type", "text", "text", userText),
                                    Map.of("type", "image_url", "image_url", Map.of("url", dataUri))))),
                    "temperature", 0.1,
                    "max_tokens", 256,
                    "stream", false);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body)))
                    .build();
            HttpResponse<String> resp = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                throw new IllegalStateException("多模态服务 HTTP " + resp.statusCode()
                        + "：" + safeHead(resp.body()));
            }
            JsonNode root = om.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            if (content.isBlank()) {
                throw new IllegalStateException("多模态服务返回空回答：" + safeHead(resp.body()));
            }
            return content.trim();
        } catch (BizException e) {
            throw e;
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.SYSTEM_ERROR, "识景服务调用失败：" + e.getMessage());
        }
    }

    // ---- 模型输出解析（剥围栏 + 截取 JSON 主体） ----
    private Map<String, Object> parseModelJson(String content) {
        try {
            String s = content.trim()
                    .replaceAll("^```(json)?\\s*", "")
                    .replaceAll("```\\s*$", "")
                    .trim();
            int l = s.indexOf('{');
            int r = s.lastIndexOf('}');
            if (l >= 0 && r > l) s = s.substring(l, r + 1);
            JsonNode node = om.readTree(s);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("spot_name", node.path("spot_name").asText(""));
            m.put("confidence", node.path("confidence").asDouble(0));
            m.put("reason", node.path("reason").asText(""));
            return m;
        } catch (Exception e) {
            log.warn("[识景] 模型输出非 JSON：{}", safeHead(content));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("spot_name", "");
            m.put("confidence", 0);
            m.put("reason", "识别服务返回格式异常");
            return m;
        }
    }

    // ---- 与景点库对账：精确 → LIKE，未命中返回 null ----
    private ScenicSpot matchSpot(String spotName) {
        List<ScenicSpot> exact = spotMapper.selectList(
                new LambdaQueryWrapper<ScenicSpot>().eq(ScenicSpot::getName, spotName));
        if (!exact.isEmpty()) return exact.get(0);
        List<ScenicSpot> like = spotMapper.selectList(
                new LambdaQueryWrapper<ScenicSpot>().like(ScenicSpot::getName, spotName).last("LIMIT 5"));
        if (like.size() == 1) return like.get(0); // 多条歧义不硬选，按未命中处理
        return null;
    }

    private double toConfidence(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(v));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String safeHead(String s) {
        return s == null ? "" : s.substring(0, Math.min(200, s.length()));
    }
}
