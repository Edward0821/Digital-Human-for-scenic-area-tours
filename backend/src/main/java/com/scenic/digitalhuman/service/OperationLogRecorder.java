package com.scenic.digitalhuman.service;

import cn.dev33.satoken.stp.StpUtil;
import com.scenic.digitalhuman.entity.SysOperationLog;
import com.scenic.digitalhuman.mapper.SysOperationLogMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 操作日志落库服务：把 AOP 切面里的 record 逻辑抽成公共服务，
 * 让「HTTP 注解路」和「WebSocket 手埋路」共用同一个出口，口径一致、不重复写。
 *
 * 两条入口：
 * 1. recordHttp() —— 切面调用，request 从 RequestContextHolder 上下文取；
 * 2. recordWs()   —— WebSocket handler 调用，没有 HTTP 上下文，显式传 uri/ip/userId。
 *
 * 审计铁律不变：落库异常全吞，绝不影响主业务（点赞/提问照常成功）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperationLogRecorder {

    private final SysOperationLogMapper operationLogMapper;
    private final LoginLogService loginLogService;

    /** HTTP 路：切面从 @OperationLog 注解拿到动作码后，调本方法落库 */
    public void recordHttp(String action, String targetType, String targetId) {
        Long userId = currentUserId();
        HttpServletRequest request = currentRequest();
        save(action, targetType, targetId, userId,
                request == null ? "(no-request)" : request.getRequestURI(),   // ★考点：uri 记真实请求地址，列 NOT NULL 所以给兜底值
                request == null ? "UNKNOWN" : request.getMethod(),             // method 列 NOT NULL，兜底避免审计自己写失败
                request == null ? null : loginLogService.clientIp(request),
                request == null ? null : request.getHeader("User-Agent"));
    }

    /** WebSocket 路：无 HTTP 上下文，uri/ip/userId 由 handler 从 session 显式带进来 */
    public void recordWs(String action, String targetType, String targetId,
                         Long userId, String uri, String ip) {
        save(action, targetType, targetId, userId,
                uri == null || uri.isBlank() ? "/ws/qa" : uri,   // uri 列 NOT NULL，兜底握手路径
                "WS", ip, null);                                   // method 列 NOT NULL，WS 固定记 "WS"
    }

    /** 统一落库出口：审计异常全吞，只记 ERROR 日志，业务返回值不受影响 */
    private void save(String action, String targetType, String targetId, Long userId,
                      String uri, String method, String ip, String userAgent) {
        try {
            SysOperationLog entity = new SysOperationLog();
            entity.setAction(action);
            entity.setTargetType(targetType);
            entity.setTargetId(targetId);
            entity.setUserId(userId);
            entity.setUsername(userId == null ? null : loginLogService.usernameOf(userId)); // 用户名冗余快照
            entity.setUri(uri);
            entity.setMethod(method);
            entity.setIp(ip);
            if (userAgent != null && userAgent.length() > 500) {
                userAgent = userAgent.substring(0, 500);
            }
            entity.setDetail(userAgent);
            operationLogMapper.insert(entity);
        } catch (Exception e) {
            // ★考点：审计失败影响业务吗？→ 不影响！e 放最后保留完整堆栈
            log.error("[审计] 操作日志落库失败（不影响主业务）：action={}", action, e);
        }
    }

    /** Sa-Token 取当前登录 ID，匿名返回 null（不信任请求体 userId） */
    private Long currentUserId() {
        try {
            Object id = StpUtil.getLoginIdDefaultNull();
            return id == null ? null : Long.valueOf(id.toString());
        } catch (Exception ignore) {
            return null;
        }
    }

    private HttpServletRequest currentRequest() {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        return attrs instanceof org.springframework.web.context.request.ServletRequestAttributes sra
                ? sra.getRequest() : null;
    }
}
