# 任务A 考点代码速记（手机看）

> 第六组 / 日志审计 + 定时任务 / 后端
> 这里是你标了 ★ 的 10 个文件的完整代码，手机上对着看，见到 ★ 就是老师可能问的点，答案就在后面。

## 怎么背（30 秒）

1. **审计中心三个 Tab = 你的三个接口**：系统日志 LOG-1（读文件）、操作日志 LOG-2（查表）、登录日志 LOG-3（查表）
2. **AOP 埋点 = 零侵入**：业务方法只加一行注解，切面自动记录
3. **定时任务 = 工程机制**：4 线程池 + Redis 锁 + 异常不上抛
4. 见到 ★ 就报"这在 X 文件第 N 行"，然后说答案

## ★ 考点速查表（先看这个，再看代码）

| 编号 | 老师问 | 一句话答案 |
|---|---|---|
| Q1 | 系统日志为什么读文件不落库 | 量大、写库贵，读落盘文件尾部就是审计窗口 |
| Q2 | 为什么倒着扫 | 看最近异常，命中 N 条即停，就是 tail N |
| Q3 | lines 为什么限 2000 | 防内存撑爆、防恶意请求 |
| Q4 | success 参数干嘛 | false 筛登录失败，连续失败=爆破信号 |
| Q5 | 怎么保证管理员才能查 | @SaCheckPermission + Sa-Token 拦截器 |
| Q6 | 为什么抽 pageData | 统一出参，前端翻页只写一套 |
| Q7 | 审计失败影响业务吗 | 不影响，try-catch 全吞，只记日志 |
| Q8 | 身份从哪取 | Sa-Token 会话，不信请求体防伪造 |
| Q9 | 为什么 @Around+finally | 成功失败都记，漏不掉失败尝试 |
| Q10 | 多实例会重复跑吗 | 不会，Redis SETNX 抢锁 |
| Q11 | 任务抛异常会挂吗 | 不会，内部 try-catch 不上抛 |

---
## 1. AuditLogController.java（审计三接口，★6处）

审计查询接口：LOG-1 系统日志读文件、LOG-2 操作日志分页、LOG-3 登录日志分页，全部 ADMIN 权限。

```java
package com.scenic.digitalhuman.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.common.ErrorCode;
import com.scenic.digitalhuman.common.Result;
import com.scenic.digitalhuman.entity.SysLoginLog;
import com.scenic.digitalhuman.entity.SysOperationLog;
import com.scenic.digitalhuman.mapper.SysLoginLogMapper;
import com.scenic.digitalhuman.mapper.SysOperationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计日志查询接口（第十二周 A2，契约 v1.4 增量 LOG-1/2/3）：全 ADMIN。
 *
 * 系统日志不落库（成本高），直接读 logback 落盘文件尾部——这正是
 * "审计你系统异常的窗口"；操作/登录日志查 sys_operation_log / sys_login_log。
 */
@Validated
@RestController
@RequestMapping("/api/v1/admin/logs")
@RequiredArgsConstructor
public class AuditLogController {

    private final SysLoginLogMapper loginLogMapper;
    private final SysOperationLogMapper operationLogMapper;

    /** LOG-1 系统日志尾部：logs/scenic.log 的 tail N 行，支持级别 + 关键字过滤 */
    @SaCheckPermission("log:audit")   // ★考点Q5：怎么保证只有管理员能查？→ 本注解 + Sa-Token 拦截器，非 ADMIN 直接拒绝；我把 log:audit 绑到了 ADMIN 角色
    @GetMapping("/system")
    public Result<Map<String, Object>> system(
            @RequestParam(defaultValue = "200") int lines,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String keyword) {
        if (lines < 1 || lines > 2000) {   // ★考点Q3：lines 为什么限 2000？→ 防止一次读太多撑爆内存，也防恶意请求
            throw new BizException(ErrorCode.BAD_PARAM, "lines 范围 1~2000");
        }
        Path log = Path.of("logs", "scenic.log");   // ★考点Q1：系统日志为什么不落库？→ 量大、写库成本高，直接读 logback 落盘文件尾部，就是"审计异常的窗口"
        List<String> all = List.of();
        if (Files.exists(log)) {
            try {
                // 只读文件尾部：Files.readAllLines 对日志量大的场景不理想，
                // 课设规模（200MB 上限、按天切分）可接受；生产可用 RandomAccessFile 反向读。
                all = Files.readAllLines(log, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new BizException(ErrorCode.SYSTEM_ERROR, "系统日志读取失败");
            }
        }
        String lvl = level == null || level.isBlank() ? null : level.trim().toUpperCase();
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        List<Map<String, Object>> rows = new ArrayList<>();
        // 从尾部倒着扫，命中 lines 条即停——不必先全量过滤再截取
        for (int i = all.size() - 1; i >= 0 && rows.size() < lines; i--) {   // ★考点Q2：为什么倒着扫？→ 审计看最近异常，命中 N 条即停，不做全量过滤再截取，这就是 tail N
            String line = all.get(i);
            if (kw != null && !line.contains(kw)) {
                continue;
            }
            if (lvl != null && !line.contains(lvl)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("line", i + 1);
            row.put("content", line);
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("file", log.toString());
        data.put("lines", rows.size());
        data.put("list", rows);
        return Result.success(data);
    }

    /** LOG-2 操作日志分页：action 过滤 */
    @SaCheckPermission("log:audit")
    @GetMapping("/operations")
    public Result<Map<String, Object>> operations(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String action) {
        if (page < 1 || size < 1 || size > 100) {
            throw new BizException(ErrorCode.BAD_PARAM, "page 从 1 开始，size 范围 1~100");
        }
        LambdaQueryWrapper<SysOperationLog> q = new LambdaQueryWrapper<>();
        if (action != null && !action.isBlank()) {
            q.eq(SysOperationLog::getAction, action.trim());
        }
        q.orderByDesc(SysOperationLog::getCreatedAt);
        Page<SysOperationLog> p = operationLogMapper.selectPage(new Page<>(page, size), q);
        return Result.success(pageData(p.getTotal(), p.getCurrent(), p.getPages(), p.getRecords()));
    }

    /** LOG-3 登录日志分页：success 过滤（连续失败 = 爆破信号） */
    @SaCheckPermission("log:audit")
    @GetMapping("/logins")
    public Result<Map<String, Object>> logins(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) Boolean success) {
        if (page < 1 || size < 1 || size > 100) {
            throw new BizException(ErrorCode.BAD_PARAM, "page 从 1 开始，size 范围 1~100");
        }
        LambdaQueryWrapper<SysLoginLog> q = new LambdaQueryWrapper<>();
        if (success != null) {
            q.eq(SysLoginLog::getSuccess, success ? 1 : 0);   // ★考点Q4：success 参数干嘛的？→ success=false 筛登录失败，连续失败=爆破信号，这就是"审计异常窗口"
        }
        q.orderByDesc(SysLoginLog::getCreatedAt);
        Page<SysLoginLog> p = loginLogMapper.selectPage(new Page<>(page, size), q);
        return Result.success(pageData(p.getTotal(), p.getCurrent(), p.getPages(), p.getRecords()));
    }

    /** 统一分页出参：total + has_more + list（契约 1.4） */
    private <T> Map<String, Object> pageData(long total, long current, long pages, List<T> records) {   // ★考点Q6：为什么抽 pageData？→ LOG-2/3 出参格式一样，复用保证契约一致，前端翻页只写一套
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", total);
        data.put("has_more", current < pages);
        data.put("list", records);
        return data;
    }
}
```

---

## 2. OperationLog.java（注解，★2处）

操作日志注解：挂在写操作方法上，RUNTIME 保留供切面反射读取。

```java
package com.scenic.digitalhuman.aop;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作日志注解（第十二周任务 A2）：挂在写操作方法上，AOP 切面自动落审计表。
 * 业务代码零侵入——这是"用 AOP 切面自动记录，不手埋"的落地。
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)   // ★高频考点：为什么是 RUNTIME 不是 CLASS？→ 切面运行时靠反射读注解属性，CLASS 运行时读不到、永远拦不住，审计失效
public @interface OperationLog {

    /** 动作码（如 like / favorite / qa:ask / file:upload） */
    String action();   // 动作码，必填（无 default）

    /** 目标类型（spot / qa / file / knowledge_doc） */
    String targetType() default "";   // 可选，有默认值，不写也不报错

    /** 目标 ID 的 SpEL 表达式（如 "#id" / "#req.spotId"），解析失败记空不阻断业务 */
    String targetId() default "";   // ★高频考点：为什么传字符串表达式不直接传值？→ 注解属性只能是编译期常量，真实 ID 运行时才知道，所以传 SpEL 让切面运行时解析
}
```

---

## 3. OperationLogAspect.java（AOP切面，★14处）

核心中的核心：@Around 拦截 + finally 记审计 + 异常全吞 + Sa-Token 取身份 + SpEL 解析。

```java
package com.scenic.digitalhuman.aop;

import cn.dev33.satoken.stp.StpUtil;
import com.scenic.digitalhuman.entity.SysOperationLog;
import com.scenic.digitalhuman.mapper.SysOperationLogMapper;
import com.scenic.digitalhuman.service.LoginLogService;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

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
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class OperationLogAspect {

    private final SysOperationLogMapper operationLogMapper;
    private final LoginLogService loginLogService;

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
        try {
            SysOperationLog entity = new SysOperationLog();
            entity.setAction(opLog.action());
            entity.setTargetType(opLog.targetType());
            entity.setTargetId(resolveTargetId(pjp, opLog.targetId()));

            try {
                Object loginId = StpUtil.getLoginIdDefaultNull();   // ★高频考点Q8：身份从哪取？→ 从 Sa-Token 会话取，不信请求体里的 userId（客户端能伪造，会把审计挂到别人头上=水平越权）
                if (loginId != null) {
                    entity.setUserId(Long.valueOf(loginId.toString()));
                }
            } catch (Exception ignore) {
                // 游客操作：匿名写操作无登录态，userId 留 NULL  ★考点：游客怎么记？→ 没登录态就留空，匿名提问也能审计
            }

            HttpServletRequest request = currentRequest();   // ★考点：怎么拿到 request？→ 切面没有 request 参数，从 RequestContextHolder 上下文取
            if (request != null) {
                entity.setUri(request.getRequestURI());   // ★考点：为什么记 uri？→ 老师点名"不同登录方式接口地址不一样"，uri 是审计关键字段
                entity.setMethod(request.getMethod());
                entity.setIp(loginLogService.clientIp(request));   // ★考点：IP 怎么取？→ XFF 首段优先，兼容反向代理
            }
            // 用户名冗余快照：只在需要时查一次（避免每次操作多一次 DB 查询）
            if (entity.getUserId() != null) {
                entity.setUsername(loginLogService.usernameOf(entity.getUserId()));   // ★考点：为什么存用户名快照？→ 用户改名后历史审计仍能追溯当时的名字
            }
            operationLogMapper.insert(entity);
        } catch (Exception e) {
            // 审计失败不影响业务：异常对象作为最后一个参数传（demo2 考点，保留完整堆栈）
            log.error("[审计] 操作日志落库失败（不影响主业务）：action={}", opLog.action(), e);   // ★高频考点Q7：审计失败影响业务吗？→ 不影响！整个 try-catch 全吞，只记 ERROR 日志，业务照常返回；异常对象 e 放最后保留完整堆栈（demo2 考点）
        }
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

    private HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes sra ? sra.getRequest() : null;
    }
}
```

---

## 4. LoginLogService.java（登录日志，★5处）

登录日志落库：成功失败都记、记 uri、异常全吞不影响登录。

```java
package com.scenic.digitalhuman.service;

import cn.dev33.satoken.stp.StpUtil;
import com.scenic.digitalhuman.common.BizException;
import com.scenic.digitalhuman.entity.SysLoginLog;
import com.scenic.digitalhuman.entity.SysUser;
import com.scenic.digitalhuman.mapper.SysLoginLogMapper;
import com.scenic.digitalhuman.mapper.SysUserMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 登录日志服务（第十二周任务 A2）：成功和失败都落库。
 * 审计要能看出爆破尝试——同一 IP/用户名连续失败即信号。
 * 所有落库异常全吞：审计绝不能把成功的登录变成失败。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginLogService {

    private final SysLoginLogMapper loginLogMapper;
    private final SysUserMapper userMapper;

    /**
     * 记一条登录日志。成功/失败都调用；失败时 failReason 非空。
     * uri 从当前请求上下文取（不同登录方式入口 URI 可能不同——老师点名要点）。
     */
    public void record(String username, Long userId, String ip,
                       boolean success, String failReason) {
        try {
            SysLoginLog logEntity = new SysLoginLog();
            logEntity.setUsername(username == null || username.isBlank() ? "(unknown)" : username);
            logEntity.setUserId(userId);
            logEntity.setIp(ip);
            logEntity.setSuccess(success ? 1 : 0);   // ★高频考点：登录日志记什么？→ 成功(true→1)/失败(false→0)都记，连续失败=爆破信号，这是审计异常的窗口
            logEntity.setFailReason(failReason);   // ★考点：失败原因哪来的？→ AuthService 捕获异常后由 failReason() 提取的可读信息
            HttpServletRequest request = currentRequest();
            if (request != null) {
                logEntity.setUri(request.getRequestURI());   // ★考点：为什么记 uri？→ 老师点名"不同登录方式接口地址不一样"，uri 用来区分密码登录/邮箱登录入口
                String ua = request.getHeader("User-Agent");
                if (ua != null && ua.length() > 500) {
                    ua = ua.substring(0, 500);
                }
                logEntity.setUserAgent(ua);
            } else {
                logEntity.setUri("(no-request-context)");
            }
            loginLogMapper.insert(logEntity);
        } catch (Exception e) {
            // 异常对象作为最后一个参数传（demo2 考点）
            log.error("[审计] 登录日志落库失败（不影响登录主流程）：username={}", username, e);   // ★高频考点：审计失败影响登录吗？→ 不影响！异常全吞，绝不能因为写日志把成功登录变成失败；e 放最后保留堆栈
        }
    }

    /** 从请求头取真实 IP：X-Forwarded-For 首段优先，兼容直连场景 */
    public String clientIp(HttpServletRequest request) {   // ★考点：真实 IP 怎么取？→ X-Forwarded-For 首段优先（兼容反代），其次 X-Real-IP，最后 getRemoteAddr 兜底
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String xri = request.getHeader("X-Real-IP");
        if (xri != null && !xri.isBlank()) {
            return xri.trim();
        }
        return request.getRemoteAddr();
    }

    /** 用户名冗余快照（供 AOP 切面用）；查不到返回 null，不抛异常 */
    public String usernameOf(Long userId) {
        try {
            SysUser user = userMapper.selectById(userId);
            return user == null ? null : user.getUsername();
        } catch (Exception e) {
            log.debug("[审计] 用户名快照查询失败：userId={} err={}", userId, e.getMessage());
            return null;
        }
    }

    /** 从 BizException 提取可读的失败原因（供 AuthService 埋点用） */
    public static String failReason(Exception e) {
        if (e instanceof BizException) {
            return e.getMessage();
        }
        return e.getClass().getSimpleName();
    }

    /** Sa-Token 当前登录 ID（供 AuthService 埋点用，匿名返回 null） */
    public static Long currentUserId() {
        try {
            Object id = StpUtil.getLoginIdDefaultNull();
            return id == null ? null : Long.valueOf(id.toString());
        } catch (Exception ignore) {
            return null;
        }
    }

    private HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes sra ? sra.getRequest() : null;
    }
}
```

---

## 5. SchedulerConfig.java（调度线程池，★3处）

4 线程池 + 优雅停机 + errorHandler，避免任务互相阻塞。

```java
package com.scenic.digitalhuman.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 定时任务调度配置（第十二周任务 A3）。
 *
 * 池大小 4 是老师工程要点第 1 条：Spring 默认单线程调度器，
 * 一个慢任务会阻塞后面所有任务的触发——四个真场景任务各占一个线程，互不拖累。
 * setWaitForTasksToCompleteOnShutdown(true)：优雅停机时等正在跑的任务收尾，
 * 避免清理任务写到一半被 kill（配合 Redis SETNX 防重入）。
 */
@Configuration
public class SchedulerConfig {

    @Bean
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);   // ★高频考点Q11：为什么不用默认单线程？→ Spring 默认单线程调度，一个慢任务会阻塞后面所有任务；配 4 线程池，四个任务互不拖累
        scheduler.setThreadNamePrefix("scenic-scheduler-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);   // ★考点：优雅停机干嘛的？→ 等正在跑的任务收尾，避免清理任务写到一半被 kill
        scheduler.setAwaitTerminationSeconds(30);
        scheduler.setErrorHandler(t ->   // ★考点：未捕获异常怎么办？→ 统一记日志，不让一个任务的异常冲垮整个调度线程
                org.slf4j.LoggerFactory.getLogger(SchedulerConfig.class)
                        .error("[定时任务] 未捕获异常", t));
        scheduler.initialize();
        return scheduler;
    }
}
```

---

## 6. TaskLock.java（防重入锁，★3处）

Redis SETNX + TTL 抢锁，防多实例/超时重入。unlock 的竞态是答辩加分点。

```java
package com.scenic.digitalhuman.scheduler;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 定时任务防重入锁（第十二周 A3）：Redis SETNX + TTL。
 *
 * 单实例部署下 @Scheduled 本身不会并发触发同一方法，但以下两种场景会重入：
 * ① 任务执行时间超过 cron 间隔（Spring 默认串行等待，恢复后可能连跑多次）；
 * ② 将来扩成多实例（每个实例各跑一遍）。SETNX 两场景都挡住。
 * TTL 兜底：进程崩在锁持有期间，锁会自动过期，不会永久卡死下一次触发。
 */
@Component
@RequiredArgsConstructor
public class TaskLock {

    private static final String PREFIX = "scenic:task:lock:";

    private final StringRedisTemplate redis;

    /**
     * 尝试获取任务锁：拿到返回 true，未拿到（别的实例/上次还在跑）返回 false。
     * @param name 任务名（唯一）
     * @param ttlSeconds 锁过期秒数，必须大于任务最长执行时间
     */
    public boolean tryLock(String name, long ttlSeconds) {   // ★高频考点Q10：多实例会不会重复跑？→ 不会，SETNX 抢锁，抢到才执行
        return Boolean.TRUE.equals(redis.opsForValue()
                .setIfAbsent(PREFIX + name, "1", Duration.ofSeconds(ttlSeconds)));   // ★考点：TTL 干嘛的？→ 进程崩在锁持有期间，锁自动过期，不会永久卡死下一次触发
    }

    /** 释放锁：只在业务成功后调用；异常时不释放也可（TTL 兜底），但正常流程及时释放更稳 */
    public void unlock(String name) {
        redis.delete(PREFIX + name);   // ★加分点（答辩可主动提）：这里直接 delete 不校验 value，有竞态风险——A 的锁超时后被 B 抢到，A 干完会误删 B 的锁；生产应改 Lua CAS（比对 value 相同才删）
    }
}
```

---

## 7. QaRecordCleanupTask.java（清理任务，★4处）

每天 03:00 清 30 天前匿名问答 + 超期 tmp 目录；cron 改每分钟即可验证。

```java
package com.scenic.digitalhuman.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scenic.digitalhuman.entity.QaRecord;
import com.scenic.digitalhuman.mapper.QaRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 定时任务 1（A3）：qaRecordCleanupTask —— 每天 03:00 清理过期数据。
 * ① 30 天前的匿名会话问答记录（user_id IS NULL：游客数据，不留持久化）
 * ② 超期未完成的分片 tmp 目录（上传中途放弃的临时文件）
 *
 * 口径：
 * - 任务体整体 try-catch 不上抛：异常被吞掉，不影响下一次触发（Spring 调度器语义）。
 * - Redis SETNX 防重入：多实例/超时重入时只跑一份。
 * - cron 可调短验证（如改 "0 * * * * *" 每分钟），验证后改回。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QaRecordCleanupTask {

    /** 匿名问答保留天数 */
    @Value("${app.cleanup.qa-retain-days:30}")
    private int retainDays;

    /** 分片临时目录保留小时数（超期未完成即清理） */
    @Value("${app.cleanup.tmp-retain-hours:24}")
    private int tmpRetainHours;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    private final QaRecordMapper qaRecordMapper;
    private final TaskLock taskLock;

    /** 每天 03:00（验证时把 cron 改成 "0 * * * * *" 每分钟跑） */
    @Scheduled(cron = "${app.cleanup.qa-cron:0 0 3 * * *}")   // ★高频考点：cron 怎么验证？→ 老师要求"带时间的逻辑调短测"，演示时改成 "0 * * * * *" 每分钟跑，验证完改回 03:00
    public void cleanup() {
        if (!taskLock.tryLock("qa-record-cleanup", 600)) {   // ★考点：为什么先抢锁？→ 防重入，多实例/任务超时时只跑一份
            log.info("[定时任务] QA 记录清理：上一次仍在运行，跳过本轮");
            return;
        }
        try {
            LocalDateTime cutoff = LocalDateTime.now().minusDays(retainDays);
            int deleted = qaRecordMapper.delete(new LambdaQueryWrapper<QaRecord>()
                    .isNull(QaRecord::getUserId)
                    .lt(QaRecord::getCreatedAt, cutoff));
            log.info("[定时任务] QA 记录清理：删除 {} 天前匿名问答 {} 条", retainDays, deleted);

            cleanTmpDir();
        } catch (Exception e) {
            // 整体 try-catch 不上抛（A3 规矩）：异常只记日志，下一次触发照常
            log.error("[定时任务] QA 记录清理失败（不影响下次触发）", e);   // ★高频考点Q11：任务抛异常会挂掉调度吗？→ 不会，整体 try-catch 记日志不向上抛，下一次触发照常；异常对象 e 放最后保留堆栈
        } finally {
            taskLock.unlock("qa-record-cleanup");   // ★考点：finally 释放锁？→ 保证成功/失败都释放，配合 TTL 双保险
        }
    }

    /** 清理超期的分片临时目录（只删 tmp/ 下以时间戳命名的目录，不碰最终目录） */
    private void cleanTmpDir() {
        Path tmpRoot = Path.of(uploadDir, "tmp");
        if (!Files.exists(tmpRoot) || !Files.isDirectory(tmpRoot)) {
            return;
        }
        long cutoff = System.currentTimeMillis() - (long) tmpRetainHours * 3600_000;
        int removed = 0;
        try (var stream = Files.list(tmpRoot)) {
            List<Path> dirs = stream.filter(Files::isDirectory).toList();
            for (Path dir : dirs) {
                try {
                    if (Files.getLastModifiedTime(dir).toMillis() < cutoff) {
                        try (var walk = Files.walk(dir)) {
                            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (Exception ignore) {
                                    // 单个文件删不掉不中断整批
                                }
                            });
                        }
                        removed++;
                    }
                } catch (Exception e) {
                    log.debug("[定时任务] 临时目录清理跳过：{} err={}", dir, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("[定时任务] 扫描临时目录失败", e);
        }
        log.info("[定时任务] 分片临时目录清理：删除 {} 个超期目录", removed);
    }
}
```

---

## 8. DashboardStatsTask.java（大屏统计，★1处）

每 5 分钟预聚合大屏统计写 Redis，把重计算和轻查询解耦。

```java
package com.scenic.digitalhuman.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scenic.digitalhuman.entity.QaRecord;
import com.scenic.digitalhuman.mapper.QaRecordMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 定时任务 2（A3）：dashboardStatsTask —— 每 5 分钟预聚合大屏统计进 Redis。
 *
 * 配合大屏前端分钟级刷新（决策 16）：前端 60s 拉一次接口，接口直接读 Redis 现成值，
 * 不让每次刷新都打 SQL 聚合。任务把"重计算"和"轻查询"解耦。
 *
 * 口径同 A3：整体 try-catch 不上抛 + SETNX 防重入 + cron 可调短验证。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DashboardStatsTask {

    /** 大屏统计 key：按天隔离，跨天自动翻页 */
    public static final String STATS_PREFIX = "scenic:dashboard:stats:";
    private static final Duration STATS_TTL = Duration.ofDays(7);

    private final QaRecordMapper qaRecordMapper;
    private final StringRedisTemplate redis;
    private final TaskLock taskLock;

    /** 每 5 分钟（验证时改 "${app.dashboard.cron:0 * * * * *}" 每分钟） */
    @Scheduled(cron = "${app.dashboard.cron:0 0/5 * * * *}")   // ★考点：这个任务干嘛的？→ 每5分钟预聚合大屏统计写 Redis，把"重计算"和"轻查询"解耦；验证时改每分钟
    public void refreshStats() {
        if (!taskLock.tryLock("dashboard-stats", 240)) {
            log.info("[定时任务] 大屏统计：上一次仍在运行，跳过本轮");
            return;
        }
        try {
            String today = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
            String key = STATS_PREFIX + today;

            LocalDateTime startOfDay = LocalDate.now().atStartOfDay();
            List<QaRecord> todayRows = qaRecordMapper.selectList(new LambdaQueryWrapper<QaRecord>()
                    .ge(QaRecord::getCreatedAt, startOfDay));

            long totalQa = todayRows.size();
            long good = todayRows.stream().filter(r -> "GOOD".equals(r.getSatisfaction())).count();
            long bad = todayRows.stream().filter(r -> "BAD".equals(r.getSatisfaction())).count();
            double avgLatency = todayRows.stream()
                    .filter(r -> r.getLatencyMs() != null)
                    .mapToInt(QaRecord::getLatencyMs)
                    .average().orElse(0.0);

            redis.opsForValue().set(key,
                    String.format("qa=%d,good=%d,bad=%d,avgLatency=%.1f", totalQa, good, bad, avgLatency),
                    STATS_TTL);
            log.info("[定时任务] 大屏统计已刷新：key={} qa={} good={} bad={} avgLatency={}",
                    key, totalQa, good, bad, avgLatency);
        } catch (Exception e) {
            log.error("[定时任务] 大屏统计刷新失败（不影响下次触发）", e);
        } finally {
            taskLock.unlock("dashboard-stats");
        }
    }
}
```

---

## 9. RecommendRefreshTask.java（画像刷新，★2处）

每 10 分钟给 Flink 画像 key 续期 + 清空壳；redis.keys() 换 SCAN 是加分点。

```java
package com.scenic.digitalhuman.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;

/**
 * 定时任务 3（A3）：recommendRefreshTask —— 每 10 分钟预热/过期清理画像 key。
 *
 * 配合 Flink 用户兴趣计算（组长任务）：Flink 把画像写进 Redis scenic:profile:{sessionId}，
 * 本任务负责两件事：
 * ① 扫出即将过期的 profile key 续期（活跃会话画像保留）；
 * ② 清掉已被 Flink 标记删除的空壳 key（避免推荐接口返回空壳卡片——前端口径）。
 * Flink 未上线前本任务空转打日志，不影响系统启动。
 *
 * 口径同 A3：整体 try-catch 不上抛 + SETNX 防重入 + cron 可调短验证。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecommendRefreshTask {

    private static final String PROFILE_PREFIX = "scenic:profile:";
    private static final Duration PROFILE_TTL = Duration.ofDays(7);

    private final StringRedisTemplate redis;
    private final TaskLock taskLock;

    /** Flink 画像 TTL 阈值：剩余不足 1 天的续期 */
    @Value("${app.recommend.refresh-threshold-seconds:86400}")
    private long refreshThresholdSeconds;

    /** 每 10 分钟（验证时改 "${app.recommend.cron:0 * * * * *}" 每分钟） */
    @Scheduled(cron = "${app.recommend.cron:0 0/10 * * * *}")   // ★考点：这个任务干嘛的？→ 每10分钟给 Flink 画像 key 续期 + 清空壳，Flink 没上线时空转不影响启动
    public void refreshProfiles() {
        if (!taskLock.tryLock("recommend-refresh", 480)) {   // ★加分点（主动提）：redis.keys() 生产会阻塞 Redis，应换 SCAN 游标扫描
            log.info("[定时任务] 推荐画像刷新：上一次仍在运行，跳过本轮");
            return;
        }
        try {
            Set<String> keys = redis.keys(PROFILE_PREFIX + "*");
            if (keys == null || keys.isEmpty()) {
                log.debug("[定时任务] 推荐画像刷新：暂无 profile key（Flink 未上线时正常）");
                return;
            }
            int refreshed = 0;
            int removed = 0;
            for (String key : keys) {
                Long ttl = redis.getExpire(key);
                String value = redis.opsForValue().get(key);
                if (value == null || value.isBlank() || "{}".equals(value)) {
                    redis.delete(key);
                    removed++;
                } else if (ttl != null && ttl >= 0 && ttl < refreshThresholdSeconds) {
                    redis.expire(key, PROFILE_TTL);
                    refreshed++;
                }
            }
            log.info("[定时任务] 推荐画像刷新：扫描 {} 个，续期 {} 个，清理空壳 {} 个",
                    keys.size(), refreshed, removed);
        } catch (Exception e) {
            log.error("[定时任务] 推荐画像刷新失败（不影响下次触发）", e);
        } finally {
            taskLock.unlock("recommend-refresh");
        }
    }
}
```

---

## 10. logback-spring.xml（日志采集，★6处）

日志采集配置：异步写入 + 按天切分 + .gz 压缩 + 双兜底 + additivity=false 防重复 + token 脱敏。

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!--
  日志采集配置（第十二周任务 A1 / 课件 demo2-demo4 全部考点）
  Spring Boot 默认用 logback，无需加依赖，本文件放 resources 即自动生效。

  六条验收点对应：
  1. ConsoleAppender（开发看）+ RollingFileAppender（按天 + 单文件 10MB 切分）
  2. SizeAndTimeBasedRollingPolicy：.gz 归档、maxHistory=30、totalSizeCap=200MB 双兜底
  3. AsyncAppender 包住文件 appender：业务线程只进队列，不等慢磁盘（neverBlock=false）
  4. 按包隔离：业务包 com.scenic.digitalhuman = DEBUG，root = INFO（第三方框架不刷屏）
  5. 业务 logger additivity="false"：只走自己的 appender，不向 root 冒泡 → 控制台不重复
  6. pattern 不含请求查询串 / Authorization 头（web 安全第 24 关：日志泄 token）

  另：代码规范两条（demo2 考点）在本文件注释后附"规范提醒"，需业务代码配合：
  - 异常对象作为最后一个参数传 log.error("xxx", e)，不 getMessage() 拼字符串（丢堆栈）
  - 不 log-and-throw：中间层要么消费异常，要么原样上抛，由 GlobalExceptionHandler 统一收口
-->
<configuration scan="true" scanPeriod="60 seconds" debug="false">

    <!-- 日志根目录：相对项目根，docker 部署时挂卷即可持久化 -->
    <property name="LOG_DIR" value="logs"/>

    <!-- 统一 pattern：时间 | 级别 | 线程 | logger | traceId(MDC，无则-) | 消息
         刻意不含 %requestURL / %queryString / %header{Authorization}：
         web 安全第 24 关——日志里写查询串和 Authorization 等于把 token 落盘留存 -->
    <property name="CONSOLE_PATTERN"
              value="%d{yyyy-MM-dd HH:mm:ss.SSS} %highlight(%-5level) [%thread] %cyan(%logger{36}) - %msg%n"/>
    <!-- ★web安全考点：pattern 刻意不含 %queryString / %header{Authorization}——日志里写查询串和 token 等于把凭据落盘留存 -->
    <property name="FILE_PATTERN"
              value="%d{yyyy-MM-dd HH:mm:ss.SSS} %-5level [%thread] %logger{36} [%X{traceId:-}] - %msg%n"/>

    <!-- ============ 1. 控制台 Appender（开发期实时看） ============ -->
    <appender name="CONSOLE" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <pattern>${CONSOLE_PATTERN}</pattern>
            <charset>UTF-8</charset>
        </encoder>
    </appender>

    <!-- ============ 2. 滚动文件 Appender（按天 + 单文件 10MB 双切分） ============ -->
    <appender name="FILE" class="ch.qos.logback.core.rolling.RollingFileAppender">
        <file>${LOG_DIR}/scenic.log</file>
        <rollingPolicy class="ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy">
            <!-- %i 是同一天内超过 10MB 后的序号，`.gz` 表示归档即压缩（省磁盘） -->
            <fileNamePattern>${LOG_DIR}/scenic.%d{yyyy-MM-dd}.%i.log.gz</fileNamePattern>   <!-- ★考点：.gz 干嘛的？→ 归档即压缩省磁盘；按天切分+单文件超 10MB 再切序号 %i -->
            <maxFileSize>10MB</maxFileSize>
            <maxHistory>30</maxHistory>   <!-- ★考点：maxHistory？→ 只保留 30 天归档，防日志无限增长 -->
            <!-- 双兜底：即使按天算没超 30 天，总大小到 200MB 也删最老的 -->
            <totalSizeCap>200MB</totalSizeCap>   <!-- ★高频考点：双兜底是什么？→ maxHistory(按天数) + totalSizeCap(按总大小)，两个维度都限制，防止磁盘被撑爆 -->
        </rollingPolicy>
        <encoder>
            <pattern>${FILE_PATTERN}</pattern>
            <charset>UTF-8</charset>
        </encoder>
    </appender>

    <!-- ============ 3. 异步 Appender（包住文件，业务线程不等待磁盘 IO） ============ -->
    <appender name="ASYNC_FILE" class="ch.qos.logback.classic.AsyncAppender">   <!-- ★高频考点：为什么用异步 Appender？→ 业务线程只把日志丢进队列就返回，不等慢磁盘 IO，不拖慢接口响应 -->
        <appender-ref ref="FILE"/>
        <!-- 队列满时是否阻塞业务线程：false = 阻塞（不丢日志，课设口径；生产高吞吐可设 true 丢弃） -->
        <neverBlock>false</neverBlock>
        <!-- discardingThreshold 默认队列容量 20%；队列剩 20% 时开始丢 TRACE/DEBUG/INFO，
             保留 WARN/ERROR——避免日志洪峰时把关键错误丢掉 -->
        <queueSize>512</queueSize>
        <includeCallerData>false</includeCallerData>
    </appender>

    <!-- ============ 4/5. 业务包独立 logger：DEBUG + additivity=false ============
         additivity=false 是 demo4 核心考点：不让日志再冒泡到 root，
         否则同一条业务日志会在控制台打两遍（业务 logger 一次 + root 一次）。 -->
    <logger name="com.scenic.digitalhuman" level="DEBUG" additivity="false">   <!-- ★高频考点(demo4)：additivity=false 干嘛的？→ 不让日志冒泡到 root，否则同一条业务日志控制台打两遍；业务包 DEBUG、root INFO 是按包隔离 -->
        <appender-ref ref="CONSOLE"/>
        <appender-ref ref="ASYNC_FILE"/>
    </logger>

    <!-- root = INFO：Spring/Kafka/MyBatis 等第三方框架只打 INFO 以上，不刷屏 -->
    <root level="INFO">
        <appender-ref ref="CONSOLE"/>
        <appender-ref ref="ASYNC_FILE"/>
    </root>

    <!--
      规范提醒（写业务代码时遵守，答辩会问）：
      - 异常对象作为最后一个参数：log.error("[QA落库] 失败", e);  ✅ 保留完整堆栈
        不要 log.error("[QA落库] 失败：" + e.getMessage());        ❌ 只剩一行消息，排障没堆栈
      - 不 log-and-throw：中间层 catch 后要么自己消化（记日志后 return），
        要么原样 throw 给 GlobalExceptionHandler 统一转 Result，
        不要 catch 里 log.error 再 throw new RuntimeException(e) —— 同一异常被记两次。
    -->
</configuration>
```

---

## 答辩收尾一句（背下来）

> 我做的是后端支撑：logback 采集日志落盘，AOP 切面自动埋点，三个查询接口给前端审计中心提供数据，定时任务做清理和预聚合。页面上三个 Tab 展示的就是我接口的数据。

*本文档由源码直接聚合生成，★ 注释与 IDEA 中代码完全一致。*
