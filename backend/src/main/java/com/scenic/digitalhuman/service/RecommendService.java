package com.scenic.digitalhuman.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 推荐服务（REC-1，第十三周追加任务一）。
 *
 * 数据源：Flink TrackProfileJob 产出的 Redis Hash `scenic:profile:{sessionId}`
 * （field=itemId，value=滑动窗口累计权重，TTL 3 天自然衰减）。
 *
 * 口径：
 * - 按分数倒序取 topN，返回 { itemId, score }；
 * - 无画像/会话不存在 → 返回空数组——前端拿到空数组就隐藏推荐位，
 *   绝不返回假数据（契约原文：无画像返回空数组）；
 * - itemId 目前是前端卡片代号（ldf-buddha 等），与 scenic_spot.id 不同源——
 *   课设口径：画像 itemId 即前端展示标识，14 周接 SPOT 真数据时统一，
 *   接口层不做景点存在性校验（契约原文）。
 */
@Service
@RequiredArgsConstructor
public class RecommendService {

    /** 画像 key 前缀（与 Flink RedisProfileSink 写入键严格一致） */
    private static final String PROFILE_PREFIX = "scenic:profile:";

    private final StringRedisTemplate redis;

    /** 读画像 Hash → 按权重倒序 → topN。任何异常都按"无画像"处理返回空列表（推荐位静默隐藏） */
    public List<Map<String, Object>> recommend(String sessionId, int size) {
        try {
            Map<Object, Object> hash = redis.opsForHash().entries(PROFILE_PREFIX + sessionId);
            if (hash.isEmpty()) {
                return List.of();
            }
            return hash.entrySet().stream()
                    .map(e -> Map.entry(String.valueOf(e.getKey()), toNumber(e.getValue())))
                    .sorted(Comparator.comparingDouble(
                            (Map.Entry<String, Number> en) -> en.getValue().doubleValue()).reversed())
                    .limit(size)
                    .map(en -> Map.<String, Object>of("itemId", en.getKey(), "score", en.getValue()))
                    .toList();
        } catch (Exception e) {
            // Redis 不可用等异常：推荐是数据面增强，静默降级为空列表，不阻塞首页
            return List.of();
        }
    }

    /** 权重值解析：Flink 写入 Math.round 后的整数字符串，容错解析（坏值按 0 处理，不让单字段炸列表） */
    private Number toNumber(Object v) {
        try {
            String s = String.valueOf(v);
            return s.contains(".") ? Double.parseDouble(s) : Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
