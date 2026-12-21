package com.scenic.digitalhuman.controller;

import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.SpotService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 景点查询接口（SPOT-1/2，第十三周追加任务二，契约模块 4）。
 *
 * 路由说明：本 Controller 与 SpotLikeController 共用 /api/v1/scenic-spots 基路径——
 * Spring MVC 精确匹配优先于模板变量，GET /scenic-spots/likes 恒路由到 SpotLikeController（SPOT-5），
 * /scenic-spots/{spotId} 只接其余数字段，二者不冲突（likes 语义已占用，点赞侧注释同步）。
 *
 * 鉴权：/api/v1/scenic-spots 已在 SaTokenConfig PUBLIC_PREFIXES（游客公开），无需登录。
 */
@RestController
@RequestMapping("/api/v1/scenic-spots")
@RequiredArgsConstructor
public class SpotController {

    private final SpotService spotService;

    /**
     * SPOT-1 景点列表：GET /scenic-spots?name=&page=&size=&sort=
     * 出参契约 1.4 三件套：total + has_more + list（口头讲：total 供总条数/总页数计算，
     * has_more 让前端"下一页"判断不依赖 total 推算、也不必每次等 total COUNT 稳定，滚动加载只看 has_more）。
     */
    @GetMapping
    public Result<Map<String, Object>> list(
            @RequestParam(required = false) String name,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String sort) {
        // 分页边界校验：与 QaController.history()（QA-3）口径保持一致，防止 page=0/负数被静默接受（BUG-001）
        if (page < 1 || size < 1 || size > 100) {
            throw new BizException(ErrorCode.BAD_PARAM, "page 从 1 开始，size 范围 1~100");
        }
        return Result.success(spotService.list(name, page, size, sort));
    }

    /** SPOT-2 景点详情：GET /scenic-spots/{spotId}（id 字符串进字符串出，防 2^53） */
    @GetMapping("/{spotId}")
    public Result<Map<String, Object>> detail(@PathVariable String spotId) {
        return Result.success(spotService.detail(spotId));
    }
}
