package com.scenic.digitalhuman.controller;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.RecommendService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 推荐接口（REC-1，第十三周追加任务一）：GET /api/v1/recommend?sessionId=&size=6。
 *
 * 契约（模块 12 / v1.6）：
 * - 公开接口（匿名可用，前端 HomeView 30s 轮询"猜你想看"）；
 * - 读 Flink 产出的 Redis 画像，按分数倒序 topN；
 * - 出参 { list: [{ itemId, score }] }（契约 1.4 摘录口径）；
 * - 无画像返回空数组——前端隐藏推荐位，绝不返回假数据。
 */
@RestController
@RequestMapping("/api/v1/recommend")
@RequiredArgsConstructor
public class RecommendController {

    private final RecommendService recommendService;

    @GetMapping
    public Result<Map<String, Object>> recommend(
            @RequestParam(required = false) String sessionId,
            @RequestParam(defaultValue = "6") int size) {
        // 匿名可用但必须带 sessionId（画像键就是 sessionId，没有它无从查起）
        if (sessionId == null || sessionId.isBlank()) {
            throw new BizException(ErrorCode.BAD_PARAM, "sessionId 不能为空");
        }
        if (size < 1 || size > 50) {
            throw new BizException(ErrorCode.BAD_PARAM, "size 范围 1~50");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", recommendService.recommend(sessionId, size));
        return Result.success(data);
    }
}
