package com.eagle.system.userrole.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * 统一处理 RabbitMQ 和 HTTP 投递的账号事件，在同一事务中维护生命周期状态、用户档案副本
 * 以及默认租户成员与权威角色归属（{@code TenantMember}）。
 */
@Slf4j
@Service
public class AccountEventApplicationService {

    private static final String DEFAULT_USER_ROLE_CODE = "user";
    private static final String ADMIN_ROLE_CODE = "admin";
    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";

    private final UserRepository userRepository;
    private final AccountLifecyclePort accountLifecycle;
    private final RoleRepository roleRepository;
    private final AdminProperties adminProperties;
    private final TenantMembershipCommand tenantMembershipCommand;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public AccountEventApplicationService(
            UserRepository userRepository,
            AccountLifecyclePort accountLifecycle,
            RoleRepository roleRepository,
            AdminProperties adminProperties,
            TenantMembershipCommand tenantMembershipCommand,
            Optional<PlatformTransactionManager> transactionManager) {
        this.userRepository = userRepository;
        this.accountLifecycle = accountLifecycle;
        this.roleRepository = roleRepository;
        this.adminProperties = adminProperties;
        this.tenantMembershipCommand = tenantMembershipCommand;
        this.transactionManager = transactionManager != null ? transactionManager.orElse(null) : null;
    }

    @Transactional(rollbackFor = Exception.class)
    public void onAccountRegistered(AccountRegisteredMessage event) {
        Long accountId = event.getAccountId();
        String username = event.getUsername();
        if (accountId == null) {
            throw UserErrorCode.ACCOUNT_ID_REQUIRED.toDomainException();
        }
        if (username == null || username.isBlank()) {
            throw UserErrorCode.USERNAME_REQUIRED.toDomainException();
        }
        if (accountLifecycle.lockAndCheckDeleted(accountId)) {
            log.debug("Skipping registration for deleted accountId: {}", accountId);
            return;
        }
        if (userRepository.existsByAccountId(accountId)) {
            log.debug("User already exists for accountId: {}", accountId);
            return;
        }
        UserProfile profile = null;
        if (event.getName() != null || event.getNickname() != null || event.getAvatar() != null) {
            profile = new UserProfile(event.getAvatar(), event.getNickname(), event.getName(), null, null);
        }
        User user = User.createForAccount(accountId, username, event.getPhone(), profile);
        if (event.getEmail() != null) {
            user.updateContact(event.getEmail());
        }
        userRepository.save(user);

        boolean isAdmin = username.equals(adminProperties.getUsername());
        if (!TenantRuntime.isEnabled()) {
            Set<Long> initialRoleIds = collectDefaultRoleIds(username, isAdmin);
            tenantMembershipCommand.syncDefaultTenantMembership(accountId, initialRoleIds, isAdmin);
        } else if (isAdmin) {
            Set<Long> adminRoleIds = resolveDefaultTenantInitialRoleIds(username, true);
            tenantMembershipCommand.syncDefaultTenantMembership(accountId, adminRoleIds, true);
        }
        // 多租户开启后，普通自助注册账号初始不绑定任何租户，等待邀请或创建个人租户
        log.info("User created from AccountRegisteredMessage, accountId: {}, username: {}",
                accountId, username);
    }

    private Set<Long> resolveDefaultTenantInitialRoleIds(String username, boolean isAdmin) {
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        return TenantContextHolder.runAsTenant(defaultTenantId, () -> {
            if (transactionManager == null) {
                return collectDefaultRoleIds(username, isAdmin);
            }
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.setReadOnly(true);
            Set<Long> loaded = tx.execute(status -> collectDefaultRoleIds(username, isAdmin));
            return loaded != null ? loaded : Set.of();
        });
    }

    private Set<Long> collectDefaultRoleIds(String username, boolean isAdmin) {
        Set<Long> roleIds = new LinkedHashSet<>();
        roleRepository.findByRoleCode(DEFAULT_USER_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                roleIds::add,
                () -> log.warn("默认普通用户角色 [{}] 不存在, 跳过为新用户分配默认角色, username: {}",
                        DEFAULT_USER_ROLE_CODE, username));
        if (isAdmin) {
            roleRepository.findByRoleCode(ADMIN_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                    roleIds::add,
                    () -> log.warn("管理员角色 [{}] 不存在, 跳过为管理员用户分配 admin 角色, username: {}",
                            ADMIN_ROLE_CODE, username));
            roleRepository.findByRoleCode(SUPER_ADMIN_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                    roleIds::add,
                    () -> log.warn("超级管理员角色 [{}] 不存在, 跳过为管理员用户分配 super_admin 角色, username: {}",
                            SUPER_ADMIN_ROLE_CODE, username));
        }
        return roleIds;
    }

    @Transactional(rollbackFor = Exception.class)
    public void onAccountDeleted(AccountDeletedMessage event) {
        Long accountId = event.getAccountId();
        if (accountId == null) {
            throw UserErrorCode.ACCOUNT_ID_REQUIRED.toDomainException();
        }
        accountLifecycle.lockAndMarkDeleted(accountId);
        tenantMembershipCommand.removeAllMembershipsForAccount(accountId);
        userRepository.findByAccountId(accountId).ifPresent(user -> {
            userRepository.delete(user);
            log.info("User deleted from AccountDeletedMessage, accountId: {}",
                    accountId);
        });
    }
}
