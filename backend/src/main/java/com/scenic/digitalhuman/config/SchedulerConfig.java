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
