package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.scenic.digitalhuman.aop.OperationLog;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.SpotLikeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 景点点赞接口（SPOT-3/4/5，第十二周补口）。
 *
 * 老师原话："你要做点赞收藏，这都是操作日志"——本 Controller 是审计路 AOP 的挂载点：
 * like/unlike 写操作均挂 @OperationLog，切面自动落 sys_operation_log（审计持久化），
 * 点赞态本身由 SpotLikeService 落 Redis（业务持久化）。两路持久化详见 SpotLikeService 类注释。
 *
 * 口径：
 * - 可选鉴权：登录按 user:{id}、匿名按 sessionId（必传，缺失 10001）——与 QA-1 匿名口径一致
 * - itemId 为景点卡片标识（当前为前端乐山大佛卡片代号，SPOT-1 真数据接入后即 scenic_spot.id）
 * - Set 幂等：重复点赞不报错不重复计数（返回 first=false 供前端提示）
 */
@RestController
@RequestMapping("/api/v1/scenic-spots")
@RequiredArgsConstructor
public class SpotLikeController {

    private final SpotLikeService spotLikeService;

    /** SPOT-3 点赞：POST /scenic-spots/{itemId}/like（可选鉴权，匿名必带 sessionId） */
    @OperationLog(action = "like", targetType = "spot", targetId = "#itemId")
    @PostMapping("/{itemId}/like")
    public Result<Map<String, Object>> like(
            @PathVariable String itemId,
            @RequestParam(required = false) String sessionId,
            @RequestHeader(value = "X-Session-Id", required = false) String headerSessionId) {
        Long userId = currentUserId();
        String sid = (sessionId != null && !sessionId.isBlank()) ? sessionId : headerSessionId;
        if (userId == null && (sid == null || sid.isBlank())) {
            throw new BizException(ErrorCode.BAD_PARAM, "匿名点赞必须携带 sessionId（query 或 X-Session-Id 头）");
        }
        boolean first = spotLikeService.like(itemId, userId, sid);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("itemId", itemId);
        data.put("liked", true);
        data.put("first", first); // false=重复点赞（幂等，前端可提示"已赞过"）
        return Result.success(data);
    }

    /** SPOT-4 取消点赞：DELETE /scenic-spots/{itemId}/like（幂等：未赞过也成功） */
    @OperationLog(action = "unlike", targetType = "spot", targetId = "#itemId")
    @DeleteMapping("/{itemId}/like")
    public Result<Map<String, Object>> unlike(
            @PathVariable String itemId,
            @RequestParam(required = false) String sessionId,
            @RequestHeader(value = "X-Session-Id", required = false) String headerSessionId) {
        Long userId = currentUserId();
        String sid = (sessionId != null && !sessionId.isBlank()) ? sessionId : headerSessionId;
        if (userId == null && (sid == null || sid.isBlank())) {
            throw new BizException(ErrorCode.BAD_PARAM, "匿名取消点赞必须携带 sessionId");
        }
        spotLikeService.unlike(itemId, userId, sid);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("itemId", itemId);
        data.put("liked", false);
        return Result.success(data);
    }

    /** SPOT-5 我的点赞列表：GET /scenic-spots/likes（恢复前端"已赞"状态，刷新不丢） */
    @GetMapping("/likes")
    public Result<Map<String, Object>> myLikes(
            @RequestParam(required = false) String sessionId,
            @RequestHeader(value = "X-Session-Id", required = false) String headerSessionId) {
        Long userId = currentUserId();
        String sid = (sessionId != null && !sessionId.isBlank()) ? sessionId : headerSessionId;
        if (userId == null && (sid == null || sid.isBlank())) {
            throw new BizException(ErrorCode.BAD_PARAM, "匿名查询必须携带 sessionId");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", spotLikeService.likesOf(userId, sid));
        return Result.success(data);
    }

    /** 可选鉴权共用：未登录/异常一律按匿名（与 QA-1 口径一致） */
    private Long currentUserId() {
        try {
            Object loginId = StpUtil.getLoginIdDefaultNull();
            return loginId == null ? null : Long.valueOf(loginId.toString());
        } catch (Exception ignore) {
            return null;
        }
    }
}
