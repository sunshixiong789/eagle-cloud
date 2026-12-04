package com.eagle.common.lock;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 分布式锁公共自动配置。
 *
 * <p>启用 {@link LockProperties}，{@link DistributedLock} 实例由具体实现 starter（如 {@code eagle-redis-starter}）
 * 按 {@code eagle.lock.type} 注入。
 *
 * @author eagle
 */
@AutoConfiguration
@EnableConfigurationProperties(LockProperties.class)
public class LockAutoConfiguration {
}
