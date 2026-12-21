package com.eagle.system.file.infrastructure.adapter;

import com.eagle.system.file.domain.port.FileWriteGuard;
import com.eagle.system.tenant.query.TenantAvailabilityQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FileWriteGuardAdapter implements FileWriteGuard {

    private final TenantAvailabilityQuery tenants;

    @Override
    public void requireWritable() {
        tenants.requireWritable();
    }

    @Override
    public State lockAndCheck() {
        return switch (tenants.lockAndCheck()) {
            case WRITABLE -> State.WRITABLE;
            case PAUSED -> State.PAUSED;
            case CLOSED -> State.CLOSED;
        };
    }

    @Override
    public String lockForReservation() {
        return tenants.lockForReservation();
    }
}
