package com.eagle.system.tenant.interfaces.dto.response;

import com.eagle.system.tenant.application.dto.TenantMemberView;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 租户成员响应 DTO。
 *
 * @param id           主键 ID
 * @param tenantId     所属租户 ID
 * @param accountId    认证账号 ID
 * @param status       成员状态
 * @param owner        是否为租户拥有者
 * @param joinedAt     加入时间
 * @param lastActiveAt 最近活跃时间
 * @param roleIds      角色 ID 集合
 */
public record TenantMemberResponse(
        @Nullable Long id,
        String tenantId,
        Long accountId,
        String status,
        boolean owner,
        LocalDateTime joinedAt,
        @Nullable LocalDateTime lastActiveAt,
        Set<Long> roleIds
) {

    public TenantMemberResponse {
        roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
    }

    /**
     * 从应用层成员读模型构造响应对象。
     *
     * @param view 租户成员读模型
     * @return 租户成员响应 DTO
     */
    public static TenantMemberResponse of(TenantMemberView view) {
        return new TenantMemberResponse(
                view.id(),
                view.tenantId(),
                view.accountId(),
                view.status().name(),
                view.owner(),
                view.joinedAt(),
                view.lastActiveAt(),
                view.roleIds()
        );
    }
}
