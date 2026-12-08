package com.eagle.redis.config;

import org.redisson.config.Config;
import org.redisson.spring.starter.RedissonAutoConfigurationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Redisson 空白凭据归一化自动装配。
 *
 * <p>{@code application.yml} 常见写法 {@code spring.data.redis.password: ${REDIS_PASSWORD:}}
 * 在环境变量未配置或为空时会解析为空字符串 {@code ""}，而 Redisson 4.x 会将非 {@code null}
 * 的空串视为已设置密码并发送 {@code AUTH ""}，导致连接无密码 Redis 时报
 * {@code ERR AUTH &lt;password&gt; called without any password configured}。
 *
 * <p>本配置在 {@code RedissonAutoConfigurationV4} 初始化客户端前将空白 {@code username}/{@code password}
 * 归一化为 {@code null}，同时完整保留非空白凭据。
 *
 * @author eagle
 */
@AutoConfiguration(beforeName = "org.redisson.spring.starter.RedissonAutoConfigurationV4")
@ConditionalOnClass({RedissonAutoConfigurationCustomizer.class, Config.class})
public class RedissonBlankCredentialAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "eagleRedissonBlankCredentialCustomizer")
    public RedissonAutoConfigurationCustomizer eagleRedissonBlankCredentialCustomizer() {
        return config -> {
            String password = config.getPassword();
            if (password != null && password.isBlank()) {
                config.setPassword(null);
            }
            String username = config.getUsername();
            if (username != null && username.isBlank()) {
                config.setUsername(null);
            }
        };
    }
}
