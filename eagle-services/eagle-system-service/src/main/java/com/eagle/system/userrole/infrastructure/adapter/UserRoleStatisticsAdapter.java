package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.infrastructure.config.AdminProperties;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
class UserRoleStatisticsAdapter implements UserRoleStatisticsPort {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final AdminProperties adminProperties;
    private final AccountQueryPort accountsPort;

    @Override
    public Counts countSince(LocalDateTime since) {
        String admin = adminProperties.getUsername();
        long accounts = accountsPort.countAccounts();
        // Auth 统计不可用时，用排除内置管理员的本地用户数兜底。
        long users = accounts >= 0 ? accounts : userRepository.countByUsernameNot(admin);
        return new Counts(users, userRepository.countByCreateTimeSinceAndUsernameNot(since, admin),
                roleRepository.count(), roleRepository.countByStatus(RoleStatus.NORMAL));
    }
}
