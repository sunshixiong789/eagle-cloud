package com.eagle.system.base.infrastructure.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** 每个固定延迟任务独占一个执行线程，完成后再计时。保留 Boot 默认调度器给其他任务。 */
@Configuration(proxyBeanMethods = false)
class IsolatedTaskConfiguration {
    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler fileRecoveryScheduler() {
        return scheduler("file-recovery-");
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler recoveryMetricsScheduler() {
        return scheduler("recovery-metrics-");
    }

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler publicationScheduler() {
        return scheduler("announcement-publication-");
    }

    private static ThreadPoolTaskScheduler scheduler(String prefix) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setVirtualThreads(true);
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
