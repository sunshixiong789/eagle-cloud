package com.eagle.auth.core.domain.port;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 授权信息 DTO
 * <p>
 * auth 域通过 {@link AuthorizationPort} 获取此对象，
 * 包含构建 JWT claims 所需的展示信息、角色码以及解析落定的租户上下文。
 *
 * @param name      真实姓名（JWT claim）
 * @param avatar    头像 URL（JWT claim，供 /userinfo 渲染）
 * @param roleCodes 角色码集合（如 {@code "admin"}），用于 GrantedAuthority
 * @param tenantId  解析落定的租户编码（单租户模式或未绑定租户时为 {@code null}）
 * @author sunshixiong
 */
public record AuthorizationInfo(
        @Nullable String name,
        @Nullable String avatar,
        Set<String> roleCodes,
        @Nullable String tenantId
) {

    /**
     * 兼容构造器（默认无租户上下文）。
     *
     * @param name      真实姓名
     * @param avatar    头像 URL
     * @param roleCodes 角色码集合
     */
    public AuthorizationInfo(@Nullable String name, @Nullable String avatar, Set<String> roleCodes) {
        this(name, avatar, roleCodes, null);
    }

    /**
     * 空授权信息（新注册用户尚未分配角色时使用）
     *
     * @return 空授权信息实例
     */
    public static AuthorizationInfo empty() {
        return new AuthorizationInfo(null, null, Set.of(), null);
    }
}
