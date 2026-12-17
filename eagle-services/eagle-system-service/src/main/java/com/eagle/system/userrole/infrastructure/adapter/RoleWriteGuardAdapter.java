package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import com.eagle.system.tenant.query.TenantAvailabilityQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RoleWriteGuardAdapter implements RoleWriteGuard {

    private final TenantAvailabilityQuery tenants;

    @Override
    public void requireWritable() {
        tenants.requireWritable();
    }
}
