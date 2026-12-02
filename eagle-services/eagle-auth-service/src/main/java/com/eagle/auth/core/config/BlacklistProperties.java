package com.eagle.auth.core.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 黑名单缓存预热配置属性
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "eagle.auth.blacklist")
public class BlacklistProperties {

    /**
     * 启动时是否预热黑名单缓存
     */
    private boolean cacheWarmOnStartup = true;
}
