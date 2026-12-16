package com.eagle.common.tenant;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

/**
 * 多租户运行时配置属性（{@code eagle.tenant.*}）。
 *
 * <p>默认 {@code enabled = false} 保持既有单租户行为不变，仅在显式开启后激活租户上下文提取与事件染色。
 */
@Data
@ConfigurationProperties(prefix = "eagle.tenant")
public class TenantProperties {

    /**
     * 是否开启多租户隔离（默认关闭以保持向后兼容）。
     */
    private boolean enabled = false;

    /**
     * 默认租户 ID（单租户/系统默认租户）。
     */
    private String defaultTenantId = "0";

    /**
     * 租户标识请求头名称。
     */
    private String headerName = "X-Tenant-Id";

    /**
     * 是否允许超级管理员通过请求头切换租户上下文。
     */
    private boolean allowHeaderOverrideForSuperAdmin = true;

    /**
     * 不按租户维度隔离的全局共享缓存名称集合。
     */
    private Set<String> globalCacheNames = Set.of(
            "dict", "sys:dict", "dict:type", "auth:blacklist", "DICT_TYPE", "DICT_TYPES");
}
