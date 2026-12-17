package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantAvailabilityQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class TenantAvailabilityQueryImpl implements TenantAvailabilityQuery {

    private final TenantRepository tenants;

    @Override
    public void requireWritable() {
        lock().assertAvailable(LocalDateTime.now());
    }

    @Override
    public boolean lockAndCheck() {
        return lock().isAvailable(LocalDateTime.now());
    }

    private Tenant lock() {
        String target = TenantRuntime.isEnabled() ? TenantContextHolder.getTenantId() : TenantRuntime.getDefaultTenantId();
        if (target == null || target.isBlank() || TenantContextHolder.isIgnoreTenant()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenants.findByTenantIdForShare(target)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
    }
}
