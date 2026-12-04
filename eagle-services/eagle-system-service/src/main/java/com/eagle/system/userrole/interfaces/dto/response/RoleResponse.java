package com.eagle.system.userrole.interfaces.dto.response;

import com.eagle.system.userrole.domain.model.Role;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

public record RoleResponse(
        Long id,
        String roleName,
        String roleCode,
        @Nullable String roleDesc,
        @Nullable String roleType,
        @Nullable String dataScope,
        Integer sortOrder,
        @Nullable String status,
        LocalDateTime createTime
) {
    /** 从角色实体构造响应对象。 */
    public static RoleResponse of(Role role) {
        return new RoleResponse(
                role.getId(),
                role.getRoleName(),
                role.getRoleCode(),
                role.getRoleDesc(),
                role.getRoleType() != null ? role.getRoleType().name() : null,
                role.getDataScope() != null ? role.getDataScope().name() : null,
                role.getSortOrder(),
                role.getStatus() != null ? role.getStatus().name() : null,
                role.getCreateTime());
    }
}
