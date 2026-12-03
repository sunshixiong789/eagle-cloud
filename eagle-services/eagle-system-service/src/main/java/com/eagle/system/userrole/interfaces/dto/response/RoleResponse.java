package com.eagle.system.userrole.interfaces.dto.response;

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
}
