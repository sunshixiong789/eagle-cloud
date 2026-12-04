package com.eagle.common.lock;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 分布式锁配置（{@code eagle.lock.*}）。
 *
 * <p>控制 {@link DistributedLock} 的实现选型（当前由 {@code eagle-redis-starter} 提供 Redisson 实现）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.lock")
public class LockProperties {

    /**
     * 锁实现类型，默认 {@link Type#REDIS}（基于 Redisson）。
     */
    private Type type = Type.REDIS;

    public enum Type {
        REDIS
    }
}
