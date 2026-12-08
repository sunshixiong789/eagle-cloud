package com.eagle.system.userrole.interfaces.dto.response;

import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 授权信息视图(由用户与角色模块暴露给 auth-service /internal/authorization/{accountId} 使用)。
 * <p>
 * 仅用于跨服务契约,字段与 auth-service 端 {@code AuthorizationInfo} 对齐:
 * <ul>
 *   <li>{@code name} - 用户真实姓名,写入 JWT claim</li>
 *   <li>{@code avatar} - 头像 URL,写入 JWT claim 供前端 /userinfo 渲染</li>
 *   <li>{@code roleCodes} - 角色业务标识集合(不带 ROLE_ 前缀,前缀由 auth-service
 *       的 Spring Security 适配层添加)</li>
 *   <li>{@code tenantId} - 授权落定的租户编码（非空时序列化，兼容既有契约）</li>
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthorizationView(
        @Nullable String name,
        @Nullable String avatar,
        Set<String> roleCodes,
        @Nullable String tenantId
) {

    /**
     * 兼容构造器（默认不包含租户字段）。
     */
    public AuthorizationView(@Nullable String name, @Nullable String avatar, Set<String> roleCodes) {
        this(name, avatar, roleCodes, null);
    }

    /** 从应用层授权查询结果构造响应视图。 */
    public static AuthorizationView of(AuthorizationResult result) {
        return new AuthorizationView(result.name(), result.avatar(), result.roleCodes(), result.tenantId());
    }
}
