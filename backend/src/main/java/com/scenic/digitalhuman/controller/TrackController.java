package com.scenic.digitalhuman.controller;

import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.service.TrackService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 行为埋点上报（TRK-1，第十三周追加任务一）：POST /api/v1/track。
 *
 * 契约（模块 12 / v1.6）：
 * - body { "events": [ { eventType, sessionId, itemId, itemType?, stayMs?, ts?, userId? } ] }，上限 50 条/批
 * - 成功返回 HTTP 202（Accepted：已受理，异步走 Kafka→Flink，不承诺同步结果）
 * - 服务端白名单校验 + 60 次/分·IP 限流；入库时间一律服务端时间（客户端 ts 仅透传作参考）
 * - 发 Kafka 失败静默返回 202——埋点失败不阻塞（老师原话），但记 ERROR 日志
 * - 公开接口（游客可用），鉴权放行见 SaTokenConfig
 *
 * 字段口径（⚠️ 本接口的隐藏坑）：前端 track.js 发 camelCase（eventType/sessionId），
 * 而 Flink TrackProfileJob 解析 snake_case（event_type/session_id）——
 * 转换统一收口在 TrackService.toMessage()，两侧契约都不动。
 */
@RestController
@RequestMapping("/api/v1/track")
@RequiredArgsConstructor
public class TrackController {

    private final TrackService trackService;

    /** 埋点批量上报（TRK-1）：校验 + 限流 + 发 Kafka，全程不阻塞、不抛业务异常给游客 */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Result<Void> report(@RequestBody TrackReq req, HttpServletRequest request) {
        Long userId = currentUserId();
        trackService.report(req == null ? null : req.events(), clientIp(request), userId);
        return Result.success();
    }

    /** 取当前登录用户 ID（可选鉴权接口共用口径）：异常/未登录一律按匿名处理（同 QaController） */
    private Long currentUserId() {
        try {
            Object loginId = cn.dev33.satoken.stp.StpUtil.getLoginIdDefaultNull();
            return loginId == null ? null : Long.valueOf(loginId.toString());
        } catch (Exception ignore) {
            return null;
        }
    }

    /** 客户端 IP：优先 X-Forwarded-For 第一段（经 Nginx 反代），兜底 RemoteAddr（同 AuthController 口径） */
    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    /** TRK-1 请求体：events 批量数组（前端 track.js 攒批 10 条或 5 秒发一次） */
    public record TrackReq(List<TrackEvent> events) {
    }

    /**
     * 单条埋点事件（camelCase，与前端 track.js 出口字段对齐）：
     * ts 为客户端参考时间，服务端入库一律取服务端时间（web 安全第 19 关）。
     */
    public record TrackEvent(String eventType, String sessionId, String itemId,
                             String itemType, Long stayMs, Long ts, Long userId) {
    }
}
