package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TenantAccountLifecycleAdapter implements TenantAccountLifecyclePort {

    private final AccountLifecyclePort accountLifecycle;

    @Override
    public void lockForMembership(long accountId) {
        if (accountLifecycle.lockAndCheckDeleted(accountId)) {
            throw UserErrorCode.USER_NOT_FOUND.toNotFoundException();
        }
    }
}
