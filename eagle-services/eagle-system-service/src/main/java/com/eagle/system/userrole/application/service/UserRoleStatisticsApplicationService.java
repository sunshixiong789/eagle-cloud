package com.eagle.system.userrole.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.query.UserRoleStatisticsQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 用户与角色规模统计只读查询服务。
 *
 * <p>方法不声明外层数据库事务，使远程 {@link AccountQueryPort#countAccounts()} 不会占用数据库连接。</p>
 */
@Service
@RequiredArgsConstructor
class UserRoleStatisticsApplicationService implements UserRoleStatisticsQuery {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final AdminProperties adminProperties;
    private final AccountQueryPort accountsPort;
    private final TenantMembershipQuery tenantMembershipQuery;

    @Override
    public Counts countSince(LocalDateTime since) {
        String admin = adminProperties.getUsername();
        if (TenantRuntime.isEnabled()) {
            String tenantId = TenantContextHolder.getTenantId();
            if (tenantId == null || tenantId.isBlank()) {
                return new Counts(0, 0, roleRepository.count(), roleRepository.countByStatus(RoleStatus.NORMAL));
            }
            Set<Long> memberAccountIds = tenantMembershipQuery.findMemberAccountIds(tenantId);
            if (memberAccountIds.isEmpty()) {
                return new Counts(0, 0, roleRepository.count(), roleRepository.countByStatus(RoleStatus.NORMAL));
            }
            long users = userRepository.countByAccountIdInAndUsernameNot(memberAccountIds, admin);
            long recentUsers = userRepository.countByAccountIdInAndCreateTimeSinceAndUsernameNot(
                    memberAccountIds, since, admin);
            return new Counts(users, recentUsers, roleRepository.count(), roleRepository.countByStatus(RoleStatus.NORMAL));
        }
        long accounts = accountsPort.countAccounts();
        // Auth 统计不可用时，用排除内置管理员的本地用户数兜底。
        long users = accounts >= 0 ? accounts : userRepository.countByUsernameNot(admin);
        return new Counts(users, userRepository.countByCreateTimeSinceAndUsernameNot(since, admin),
                roleRepository.count(), roleRepository.countByStatus(RoleStatus.NORMAL));
    }
}
