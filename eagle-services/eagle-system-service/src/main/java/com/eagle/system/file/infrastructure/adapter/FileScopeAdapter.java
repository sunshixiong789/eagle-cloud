package com.eagle.system.file.infrastructure.adapter;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.system.file.domain.port.FileScopePort;
import com.eagle.system.userrole.application.query.DataScopeQuery;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class FileScopeAdapter implements FileScopePort {
    private final DataScopeQuery query;

    @Override
    public Scope current() {
        Long actor = SecurityUtils.getCurrentUserId();
        if (actor == null) {
            throw FileErrorCode.FILE_ACCESS_DENIED.toDomainException();
        }
        String tenant = TenantRuntime.isEnabled() ? TenantContextHolder.getTenantId() : TenantRuntime.getDefaultTenantId();
        if (tenant == null || tenant.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        if (SecurityUtils.hasRole("super_admin")) {
            return new Scope(tenant, true, Set.of());
        }
        var range = query.resolveScope(tenant, actor);
        return new Scope(tenant, range.all(), range.owners().stream()
                .map(String::valueOf).collect(Collectors.toSet()));
    }
}
