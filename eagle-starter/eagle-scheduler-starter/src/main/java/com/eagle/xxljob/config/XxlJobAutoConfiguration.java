package com.eagle.xxljob.config;

import com.eagle.xxljob.properties.XxlJobProperties;
import com.eagle.xxljob.support.LocalXxlJobScheduler;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

/**
 * XXL-Job 定时任务自动配置。
 *
 * <p>默认（{@code eagle.xxl-job.mode=xxl-job}）注册 {@link XxlJobSpringExecutor} 连接调度中心；
 * 单体无需 XXL-Job Admin 时可切换 {@code eagle.xxl-job.mode=local}，由 {@link LocalXxlJobScheduler}
 * 在本进程按 {@code eagle.xxl-job.local-crons} 执行 {@code @XxlJob} 任务。
 *
 * @author eagle
 */
@Slf4j
@AutoConfiguration
@ConditionalOnClass(XxlJobSpringExecutor.class)
@EnableConfigurationProperties(XxlJobProperties.class)
public class XxlJobAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "eagle.xxl-job", name = "mode", havingValue = "xxl-job", matchIfMissing = true)
    public XxlJobSpringExecutor xxlJobExecutor(XxlJobProperties properties) {
        log.info("XXL-Job executor starting, appName: {}, adminAddresses: {}",
                properties.getAppName(), properties.getAdminAddresses());

        XxlJobSpringExecutor executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(properties.getAdminAddresses());
        executor.setAccessToken(properties.getAccessToken());
        executor.setAppname(properties.getAppName());
        executor.setIp(properties.getIp());
        executor.setPort(properties.getPort());
        executor.setLogPath(properties.getLogPath());
        executor.setLogRetentionDays(properties.getLogRetentionDays());

        return executor;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "eagle.xxl-job", name = "mode", havingValue = "local")
    public LocalXxlJobScheduler localXxlJobScheduler(ApplicationContext applicationContext,
                                                     XxlJobProperties properties) {
        log.info("Eagle local @XxlJob scheduler enabled (localPoolSize={}, configuredCrons={})",
                properties.getLocalPoolSize(), properties.getLocalCrons().size());
        return new LocalXxlJobScheduler(applicationContext, properties);
    }
}
