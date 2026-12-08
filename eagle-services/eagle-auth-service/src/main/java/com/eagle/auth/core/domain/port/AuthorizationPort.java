package com.eagle.auth.core.domain.port;

import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * 授权信息查询驱动端口（Driven Port）
 * <p>
 * auth 领域通过此端口获取用户的角色码、展示信息及解析落定的租户上下文，用于构建 JWT claims。
 *
 * @author sunshixiong
 */
public interface AuthorizationPort {

    /**
     * 按账号 ID 查询授权信息（无显式租户参数）。
     *
     * @param accountId 账号 ID（与 User.accountId 关联）
     * @return 授权信息，用户不存在时返回 empty
     */
    default Optional<AuthorizationInfo> findAuthorizationInfo(Long accountId) {
        return findAuthorizationInfo(accountId, null);
    }

    /**
     * 按账号 ID 与可选目标租户编码查询授权信息。
     *
     * @param accountId 账号 ID（与 User.accountId 关联）
     * @param tenantId  可选目标租户编码（{@code null} 表示不指定特定租户）
     * @return 授权信息，用户不存在时返回 empty
     */
    Optional<AuthorizationInfo> findAuthorizationInfo(Long accountId, @Nullable String tenantId);
}
