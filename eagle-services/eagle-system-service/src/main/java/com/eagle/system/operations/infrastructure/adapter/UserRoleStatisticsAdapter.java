package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import com.eagle.system.userrole.application.query.UserRoleStatisticsQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
class UserRoleStatisticsAdapter implements UserRoleStatisticsPort {

    private final UserRoleStatisticsQuery userRoleStatisticsQuery;

    @Override
    public Counts countSince(LocalDateTime since) {
        UserRoleStatisticsQuery.Counts counts = userRoleStatisticsQuery.countSince(since);
        return new Counts(counts.users(), counts.newUsers(), counts.roles(), counts.enabledRoles());
    }
}
