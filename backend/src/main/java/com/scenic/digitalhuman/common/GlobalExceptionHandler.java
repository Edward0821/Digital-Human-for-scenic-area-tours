package com.scenic.digitalhuman.common;

import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常处理：所有异常统一转成 Result 返回，堆栈只进日志不进响应（安全自检第 10 条）。
 * 参数错 → 10001；业务异常透传错误码；系统错 → 50000 + traceId（可观测第 9 条）。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValidException(MethodArgumentNotValidException e) {
        // 同一字段挂多条约束（@NotBlank + @Size）时违反顺序不保证——"空缺"优先于"格式/长度"：
        // 空是更早、更根本的错误，且"不能为空"是既有口径（Apifox 反例断言依赖此消息），保持稳定
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .sorted(java.util.Comparator.comparing(m -> !m.contains("不能为空")))
                .findFirst()
                .orElse("参数校验失败");
        return Result.fail(ErrorCode.BAD_PARAM, message);
    }

    // ---- 卡 A-2：参数类异常精确化，禁止漏网到 50000 ----

    /** 路径/查询参数类型不匹配（如 /roles/abc 传给 Long roleId）→ 10001，message 带字段名与期望类型 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<Void> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        String field = e.getName();
        String expected = e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "目标类型";
        return Result.fail(ErrorCode.BAD_PARAM, "参数 [" + field + "] 类型错误，期望 " + expected);
    }

    /** 必填查询参数缺失（?q= 没带）→ 10001，message 带字段名 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParam(MissingServletRequestParameterException e) {
        return Result.fail(ErrorCode.BAD_PARAM, "缺少必填参数 [" + e.getParameterName() + "]");
    }

    /** 请求体 JSON 格式错误（缺引号/类型不符/非 JSON）→ 10001，前端可直接提示"提交内容格式有误" */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<Void> handleUnreadable(HttpMessageNotReadableException e) {
        log.warn("请求体解析失败: {}", e.getMessage());
        return Result.fail(ErrorCode.BAD_PARAM, "请求体 JSON 格式错误");
    }

    /** @Validated 方法级参数注解（如 @RequestParam 上的 @Size/@Pattern）触发 → 10001，透出注解 message */
    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraintViolation(ConstraintViolationException e) {
        String message = e.getConstraintViolations().stream()
                .map(v -> v.getMessage())
                .findFirst()
                .orElse("参数校验失败");
        return Result.fail(ErrorCode.BAD_PARAM, message);
    }

    @ExceptionHandler(BizException.class)
    public Result<Object> handleBizException(BizException e) {
        return Result.fail(e.getCode(), e.getMessage(), e.getData());
    }

    // Sa-Token 异常映射（全项目口径统一为 HTTP 200 + 业务码，前端拦截器按 code 处理）
    @ExceptionHandler(cn.dev33.satoken.exception.NotLoginException.class)
    public Result<Object> handleNotLogin(cn.dev33.satoken.exception.NotLoginException e) {
        return Result.fail(ErrorCode.UNAUTHORIZED, "未登录或登录已过期，请重新登录");
    }

    @ExceptionHandler(cn.dev33.satoken.exception.NotPermissionException.class)
    public Result<Object> handleNotPermission(cn.dev33.satoken.exception.NotPermissionException e) {
        return Result.fail(ErrorCode.ROLE_DENIED, "无权限执行该操作");
    }

    @ExceptionHandler(cn.dev33.satoken.exception.NotRoleException.class)
    public Result<Object> handleNotRole(cn.dev33.satoken.exception.NotRoleException e) {
        return Result.fail(ErrorCode.ROLE_DENIED, "角色权限不足");
    }

    // Spring 6.1+ 对未匹配路径抛 NoResourceFoundException，不单独处理会被下方
    // Exception 兜底成 50000"系统内部错误"——前端调错路径时无从排查
    @ExceptionHandler(NoResourceFoundException.class)
    public Result<Void> handleNoResource(NoResourceFoundException e) {
        return Result.fail(ErrorCode.NOT_FOUND, "请求的接口不存在，请检查路径拼写");
    }

    @ExceptionHandler(Exception.class)
    public Result<Void> handleException(Exception e) {
        log.error("未捕获异常", e);
        return Result.fail(ErrorCode.SYSTEM_ERROR, "系统内部错误，请稍后重试");
    }
}
