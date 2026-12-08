package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.TenantMember;

import java.util.Comparator;

/**
 * 租户成员优先级排序器：按 {@code lastActiveAt DESC NULLS LAST} → 默认租户 {@code "0"} → {@code joinedAt ASC}。
 */
public final class TenantMembershipOrdering {

    private TenantMembershipOrdering() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 构造与当前运行时默认租户一致的成员选择比较器。
     *
     * @return 租户成员比较器
     */
    public static Comparator<TenantMember> priorityComparator() {
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        return Comparator
                .comparing(TenantMember::getLastActiveAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(member -> !defaultTenantId.equals(member.getTenantId()))
                .thenComparing(TenantMember::getJoinedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(TenantMember::getTenantId);
    }
}
