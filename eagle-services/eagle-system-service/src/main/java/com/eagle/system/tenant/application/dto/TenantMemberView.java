package com.eagle.system.tenant.application.dto;

import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 租户成员应用层读模型。
 *
 * @param id           主键 ID
 * @param tenantId     所属租户 ID
 * @param accountId    认证账号 ID
 * @param status       成员状态
 * @param owner        是否为租户拥有者
 * @param joinedAt     加入时间
 * @param lastActiveAt 最近活跃时间
 * @param roleIds      租户内角色 ID 集合
 */
public record TenantMemberView(
        @Nullable Long id,
        String tenantId,
        Long accountId,
        TenantMemberStatus status,
        boolean owner,
        LocalDateTime joinedAt,
        @Nullable LocalDateTime lastActiveAt,
        Set<Long> roleIds
) {

    public TenantMemberView {
        roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
    }

    /**
     * 从 {@link TenantMember} 聚合根构造读模型。
     *
     * @param member 租户成员聚合根
     * @return 租户成员读模型
     */
    public static TenantMemberView of(TenantMember member) {
        return new TenantMemberView(
                member.getId(),
                member.getTenantId(),
                member.getAccountId(),
                member.getStatus(),
                member.isOwner(),
                member.getJoinedAt(),
                member.getLastActiveAt(),
                Set.copyOf(member.getRoleIds())
        );
    }
}
