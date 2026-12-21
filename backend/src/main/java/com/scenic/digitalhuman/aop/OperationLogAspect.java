package com.scenic.digitalhuman.aop;

import com.scenic.digitalhuman.service.OperationLogRecorder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;

/**
 * 操作日志 AOP 切面（第十二周任务 A2 核心）：@Around 自动记录写操作。
 *
 * 关键口径：
 * 1. 审计绝不能影响主业务——切面里 try-catch 全吞，落库失败只记 ERROR 日志，
 *    原业务方法照常返回（pjp.proceed() 的结果原样吐回去）。
 * 2. 用户身份从 Sa-Token 取（不信任请求体里的 userId——防水平越权伪造审计主体）。
 * 3. IP/URI 从 HttpServletRequest 取；targetId 用 SpEL 从方法参数解析。
 * 4. @Around 而非 @AfterReturning：既能拿到执行结果，也能在业务抛异常时照常记录尝试。
 * 5. 落库细节抽到 OperationLogRecorder，HTTP 切面与 WebSocket 手埋共用同一出口。
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class OperationLogAspect {

    private final OperationLogRecorder recorder;

    private final SpelExpressionParser parser = new SpelExpressionParser();
    private final DefaultParameterNameDiscoverer paramDiscoverer = new DefaultParameterNameDiscoverer();

    @Around("@annotation(opLog)")   // ★考点：怎么知道拦哪些方法？→ 拦所有标了 @OperationLog 的方法，注解和切面靠这个表达式配对
    public Object around(ProceedingJoinPoint pjp, OperationLog opLog) throws Throwable {
        // finally 里记审计：业务正常返回或抛异常都留下"尝试过"的痕迹；
        // 审计自身的异常全吞，不改变业务返回值与异常语义。
        try {
            return pjp.proceed();   // ★高频考点Q9：为什么 @Around+finally 不用 @AfterReturning？→ 成功失败都记，业务抛异常也留下"尝试过"的痕迹；AfterReturning 只在成功时触发会漏记失败
        } finally {
            record(pjp, opLog);   // ★考点：finally 的作用？→ 兜住成功和失败两种情况，一次都不漏
        }
    }

    private void record(ProceedingJoinPoint pjp, OperationLog opLog) {
        // 落库细节委托给公共服务；切面只负责「解析 SpEL → 调服务」，职责单一
        recorder.recordHttp(opLog.action(), opLog.targetType(), resolveTargetId(pjp, opLog.targetId()));
    }

    /** 从方法参数解析 targetId 的 SpEL 表达式；解析失败返回 null，不抛异常影响业务 */
    private String resolveTargetId(ProceedingJoinPoint pjp, String expression) {
        if (expression == null || expression.isBlank()) {
            return null;
        }
        try {
            MethodSignature sig = (MethodSignature) pjp.getSignature();
            Method method = sig.getMethod();
            String[] names = paramDiscoverer.getParameterNames(method);
            if (names == null) {
                return null;
            }
            EvaluationContext ctx = new StandardEvaluationContext();
            Object[] args = pjp.getArgs();
            for (int i = 0; i < names.length && i < args.length; i++) {
                ctx.setVariable(names[i], args[i]);   // ★考点：#req 语义名怎么来的？→ DefaultParameterNameDiscoverer 从方法签名取参数真名
                // 兼容未开 -parameters 的构建：同时暴露 #p0/#p1 索引变量
                ctx.setVariable("p" + i, args[i]);   // ★高频考点：为什么注解里写 #p0 而不是 #req？→ 项目没开 -parameters 编译，运行时拿不到参数真名，所以用 #p0/#p1 索引兜底
            }
            for (int i = 0; i < args.length; i++) {
                ctx.setVariable("p" + i, args[i]);
            }
            Object value = parser.parseExpression(expression).getValue(ctx);   // ★考点：targetId 怎么解析？→ SpEL 从方法参数求值，延迟到运行时
            return value == null ? null : String.valueOf(value);
        } catch (Exception e) {
            log.debug("[审计] targetId SpEL 解析失败，留空：expr={} err={}", expression, e.getMessage());   // ★考点：解析失败会怎样？→ catch 掉留空，不阻断业务，最多审计记录少个 ID
            return null;
        }
    }
}
