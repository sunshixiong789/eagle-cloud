package com.eagle.system.operations.domain.port;

import java.time.LocalDateTime;

public interface UserRoleStatisticsPort {

    record Counts(long users, long newUsers, long roles, long enabledRoles) {}

    Counts countSince(LocalDateTime since);
}
