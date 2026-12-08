package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.rag.RagService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RAG 管理口（第十四周 G3，ADMIN）：
 * - POST /admin/rag/reindex 全量重建向量索引（语料分片 → 向量化 → 灌库）
 * - GET  /admin/rag/status  索引状态（文档数/就绪标志/模型回显）
 * - GET  /admin/rag/try     试问（不走热点缓存，直看检索与生成效果 + 出处）——
 *                           验收盲测与 G6 评阅仲裁用，游客问答走 QA-1 不变
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RagController {

    private final RagService ragService;

    @SaCheckPermission("log:audit")
    @PostMapping("/admin/rag/reindex")
    public Result<Map<String, Object>> reindex() {
        try {
            return Result.success(ragService.reindex());
        } catch (IllegalStateException e) {
            throw new BizException(ErrorCode.BAD_PARAM, e.getMessage());
        }
    }

    @SaCheckPermission("log:audit")
    @GetMapping("/admin/rag/status")
    public Result<Map<String, Object>> status() {
        return Result.success(ragService.status());
    }

    @SaCheckPermission("log:audit")
    @GetMapping("/admin/rag/try")
    public Result<Map<String, Object>> tryAsk(@RequestParam String q) {
        if (q == null || q.isBlank() || q.length() > 200) {
            throw new BizException(ErrorCode.BAD_PARAM, "问题长度 1~200");
        }
        if (!ragService.isReady()) {
            throw new BizException(ErrorCode.BAD_PARAM, "RAG 未就绪：api-key 未配置或 app.rag.enabled=false");
        }
        RagService.RagAnswer answer = ragService.answer(q.trim());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("question", q.trim());
        data.put("answer", answer.answer());
        data.put("grounded", answer.grounded());
        data.put("sources", answer.sources());
        return Result.success(data);
    }
}
