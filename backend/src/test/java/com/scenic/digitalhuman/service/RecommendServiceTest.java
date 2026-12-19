package com.scenic.digitalhuman.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * 卡 D-2：RecommendService 排序与降级 Mockito 单测（隔离 Redis）。
 *
 * 考点："单元测试要隔离外部依赖"——StringRedisTemplate 全 mock。
 * 验证：权重倒序 topN、坏值容错、无画像/Redis 异常静默降级为空列表（契约口径）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("卡 D-2：RecommendService 排序与降级单测")
class RecommendServiceTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private HashOperations<String, Object, Object> hashOps;

    private RecommendService serviceWith(Map<Object, Object> profile, boolean redisBroken) {
        RecommendService service = new RecommendService(redis);
        if (redisBroken) {
            lenient().when(redis.opsForHash()).thenThrow(new RuntimeException("redis down"));
        } else {
            lenient().when(redis.opsForHash()).thenReturn(hashOps);
            lenient().when(hashOps.entries(anyString())).thenReturn(profile);
        }
        return service;
    }

    @Test
    @DisplayName("无画像（空 Hash）→ 空列表，不返回假数据")
    void recommend_emptyProfile_emptyList() {
        RecommendService service = serviceWith(Map.of(), false);
        assertTrue(service.recommend("s1", 6).isEmpty());
    }

    @Test
    @DisplayName("按权重倒序排列")
    void recommend_sortedByScoreDesc() {
        Map<Object, Object> profile = new LinkedHashMap<>();
        profile.put("spot-a", "1");
        profile.put("spot-b", "3");
        profile.put("spot-c", "2");
        RecommendService service = serviceWith(profile, false);

        List<Map<String, Object>> out = service.recommend("s1", 10);

        assertEquals("spot-b", out.get(0).get("itemId"));
        assertEquals("spot-c", out.get(1).get("itemId"));
        assertEquals("spot-a", out.get(2).get("itemId"));
    }

    @Test
    @DisplayName("topN 截断：size=2 只取前两名")
    void recommend_topNLimit() {
        Map<Object, Object> profile = new LinkedHashMap<>();
        profile.put("spot-a", "1");
        profile.put("spot-b", "3");
        profile.put("spot-c", "2");
        RecommendService service = serviceWith(profile, false);

        List<Map<String, Object>> out = service.recommend("s1", 2);

        assertEquals(2, out.size());
    }

    @Test
    @DisplayName("坏权重值容错为 0，不炸整张列表")
    void recommend_badValue_tolerated() {
        Map<Object, Object> profile = new LinkedHashMap<>();
        profile.put("spot-a", "xyz");
        profile.put("spot-b", "3");
        RecommendService service = serviceWith(profile, false);

        List<Map<String, Object>> out = service.recommend("s1", 10);

        assertEquals(2, out.size());
        assertEquals(0.0, ((Number) out.get(1).get("score")).doubleValue());
    }

    @Test
    @DisplayName("小数权重解析（Flink 写入可能带小数）")
    void recommend_decimalScore() {
        Map<Object, Object> profile = new LinkedHashMap<>();
        profile.put("spot-a", "2.5");
        profile.put("spot-b", "3");
        RecommendService service = serviceWith(profile, false);

        List<Map<String, Object>> out = service.recommend("s1", 10);

        assertEquals(3.0, ((Number) out.get(0).get("score")).doubleValue());
        assertEquals(2.5, ((Number) out.get(1).get("score")).doubleValue());
    }

    @Test
    @DisplayName("Redis 不可用 → 静默降级空列表（推荐是增强，不阻塞首页）")
    void recommend_redisDown_gracefulEmpty() {
        RecommendService service = serviceWith(Map.of(), true);
        assertTrue(service.recommend("s1", 6).isEmpty());
    }
}
