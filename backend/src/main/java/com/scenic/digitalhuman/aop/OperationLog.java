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
