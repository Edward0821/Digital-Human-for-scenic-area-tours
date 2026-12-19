package com.scenic.digitalhuman.service;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * 云端 TTS 播报服务（第十五周：数字人声音风格真音色）。
 *
 * 背景：浏览器 speechSynthesis 只有本机声优（中文常只有 1 个），pitch/rate 调参
 * 听不出差异——声音风格下拉形同虚设。改走硅基流动 CosyVoice2 云端 TTS：
 * 内置音色 anna/bella/claire/diana 等，音色差异真实可辨，mp3 直接回传前端 <audio> 播放。
 *
 * 口径：
 * - 字典 code（微软音色名）→ CosyVoice 音色映射放本服务（前端只传 code）；
 *   未匹配的 code 回退默认音色——管理端新增字典项无需改代码（与面板降级口径一致）；
 * - key 走环境变量/application-local.yml（与 RAG/识景同一把硅基流动 key），不入库；
 * - 失败抛 SYSTEM_ERROR，前端 catch 后降级回浏览器本地 speechSynthesis（追加 C 原方案兜底）；
 * - 文本长度限制 1~200（与 RAG try 同口径），防滥用长文本刷接口。
 */
@Slf4j
@Service
public class TtsService {

    /** 字典 code → CosyVoice 内置音色（全女声系，匹配数字人女性立绘形象） */
    private static final Map<String, String> CODE_TO_VOICE = Map.of(
            "zh-CN-XiaoxiaoNeural", "anna",   // 温柔女声
            "zh-CN-XiaoyiNeural",  "claire",  // 活泼女声
            "zh-CN-XiaohanNeural",  "diana"); // 沉稳女声

    private static final String DEFAULT_VOICE = "anna";

    @Value("${app.tts.base-url:https://api.siliconflow.cn/v1}")
    private String baseUrl;
    @Value("${app.tts.api-key:}")
    private String apiKey;
    @Value("${app.tts.model:FunAudioLLM/CosyVoice2-0.5B}")
    private String model;
    @Value("${app.tts.timeout-seconds:30}")
    private int timeoutSeconds;

    private HttpClient http;

    @PostConstruct
    void init() {
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** 合成语音，返回 mp3 字节（前端 Audio 直播）。未配 key 返回 null——由控制器降级处理 */
    public byte[] synthesize(String text, String dictCode) {
        if (apiKey == null || apiKey.isBlank()) {
            return null;
        }
        if (text == null || text.isBlank() || text.length() > 200) {
            throw new BizException(ErrorCode.BAD_PARAM, "播报文本长度 1~200");
        }
        String voice = CODE_TO_VOICE.getOrDefault(
                dictCode == null ? "" : dictCode.trim(), DEFAULT_VOICE);
        try {
            String body = "{\"model\":\"" + model + "\",\"input\":" + quote(text)
                    + ",\"voice\":\"" + model + ":" + voice + "\",\"response_format\":\"mp3\"}";
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/audio/speech"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<byte[]> resp = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) {
                throw new IllegalStateException("TTS 服务 HTTP " + resp.statusCode());
            }
            return resp.body();
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.SYSTEM_ERROR, "TTS 调用被中断");
        } catch (Exception e) {
            log.warn("[TTS] 合成失败：{}", e.getMessage());
            throw new BizException(ErrorCode.SYSTEM_ERROR, "TTS 合成失败，将降级本地播报");
        }
    }

    /** 手写 JSON 字符串转义（文本来自问答答案，含引号/换行），不引 Jackson 依赖保持轻量 */
    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}
