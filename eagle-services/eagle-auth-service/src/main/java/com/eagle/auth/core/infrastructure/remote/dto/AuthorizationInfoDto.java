package com.eagle.auth.core.infrastructure.remote.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 授权信息远程 DTO(auth-service 端 RestClient 反序列化用)。
 * <p>
 * 与 system-service 端 {@code com.eagle.system.userrole.interfaces.dto.response.AuthorizationView}
 * 字段对齐;两侧各自维护,新增字段保持向后兼容。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AuthorizationInfoDto(
        @Nullable String name,
        @Nullable String avatar,
        @Nullable Set<String> roleCodes,
        @Nullable String tenantId
) {

    /**
     * 兼容构造器（无租户字段）。
     */
    public AuthorizationInfoDto(@Nullable String name, @Nullable String avatar, @Nullable Set<String> roleCodes) {
        this(name, avatar, roleCodes, null);
    }
}
