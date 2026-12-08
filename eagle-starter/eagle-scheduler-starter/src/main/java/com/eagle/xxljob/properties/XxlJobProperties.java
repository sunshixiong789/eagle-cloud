package com.eagle.xxljob.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * XXL-Job 执行器配置属性。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.xxl-job")
public class XxlJobProperties {

    /**
     * 调度模式。
     */
    public enum Mode {
        /** 微服务标准模式：启动 {@code XxlJobSpringExecutor} 连接分布式调度中心。 */
        XXL_JOB,
        /** 单体本地模式：不连调度中心与 Netty 端口，使用本地线程池按 {@code local-crons} 调度 {@code @XxlJob}。 */
        LOCAL
    }

    /**
     * 调度运行模式，默认 {@link Mode#XXL_JOB}（单体聚合模式下默认由底座切为 {@link Mode#LOCAL}）。
     */
    private Mode mode = Mode.XXL_JOB;

    /**
     * 本地模式下按 {@code jobName -> Spring 6 位 Cron 表达式} 配置的本地定时表。
     */
    private Map<String, String> localCrons = new LinkedHashMap<>();

    /**
     * 本地模式调度线程池大小。
     */
    private int localPoolSize = 4;

    /**
     * 调度中心地址，多个用逗号分隔。
     */
    private String adminAddresses = "http://localhost:8080/xxl-job-admin";

    /**
     * 访问令牌。
     */
    private String accessToken = "";

    /**
     * 执行器 AppName。
     */
    private String appName = "";

    /**
     * 执行器 IP（为空则自动获取）。
     */
    private String ip = "";

    /**
     * 执行器端口（为空则自动获取可用端口）。
     */
    private int port = 0;

    /**
     * 执行器日志路径。
     */
    private String logPath = "/data/applogs/xxl-job/jobhandler";

    /**
     * 执行器日志保留天数。
     */
    private int logRetentionDays = 30;
}
