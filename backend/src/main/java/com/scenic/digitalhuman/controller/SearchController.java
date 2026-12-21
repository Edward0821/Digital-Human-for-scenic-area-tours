package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.SearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 全文搜索接口（SEARCH-1/2 + 同步管理口，第十三周任务）。
 *
 * 契约（接口清单 v1.7 增量，前后端联动开发的唯一锚点）：
 * - SEARCH-1 全文检索：游客公开（老师场景：游客搜景点）；防抖由前端做，后端只管查
 * - SEARCH-2 下拉联想：游客公开
 * - 同步管理口：ADMIN——手动全量同步；增量链路（binlog→Kafka→ES）常驻后台自动跑，
 *   两者互补：binlog 管增量实时性，全量同步管初始化与兜底修复
 */
@Validated
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SearchController {

    private final SearchService searchService;

    /** SEARCH-1 全文搜索：GET /search?q=&page=&size=（游客公开，IK 中文分词 + BM25 相关度 + em 高亮） */
    @GetMapping("/search")
    public Result<Map<String, Object>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) throws Exception {
        if (q == null || q.isBlank() || q.length() > 50) {
            throw new BizException(ErrorCode.BAD_PARAM, "搜索词长度 1~50");
        }
        if (page < 1 || size < 1 || size > 50) {
            throw new BizException(ErrorCode.BAD_PARAM, "page 从 1 开始，size 范围 1~50");
        }
        return Result.success(searchService.search(q.trim(), page, size));
    }

    /** SEARCH-2 下拉联想：GET /search/suggest?q=（游客公开，前 10 个候选名） */
    @GetMapping("/search/suggest")
    public Result<Map<String, Object>> suggest(@RequestParam String q) throws Exception {
        if (q == null || q.isBlank() || q.length() > 50) {
            throw new BizException(ErrorCode.BAD_PARAM, "联想词长度 1~50");
        }
        List<String> list = searchService.suggest(q.trim());
        return Result.success(Map.of("list", list));
    }

    /** 全量同步：POST /admin/search/sync（ADMIN；scenic_spot 全表 → ES，删索引重建幂等） */
    @SaCheckPermission("log:audit")
    @PostMapping("/admin/search/sync")
    public Result<Map<String, Object>> syncAll() throws Exception {
        return Result.success(searchService.syncAll());
    }
}
