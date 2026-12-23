package com.eagle.system.message.infrastructure.adapter;

import com.eagle.system.message.domain.port.MessageWriteGuard;
import com.eagle.system.tenant.query.TenantAvailabilityQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class MessageWriteGuardAdapter implements MessageWriteGuard {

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
}
