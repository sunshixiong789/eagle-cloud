package com.eagle.system.userrole.infrastructure.config;

import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.application.service.AccountEventApplicationService;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashSet;
import java.util.Set;

/**
 * 系统启动期数据初始化器。
 * <p>
 * 职责:
 * <ol>
 *   <li>{@link #seedSystemRoles()} 在默认租户下幂等预置系统角色 {@code super_admin} / {@code admin} / {@code user}。</li>
 *   <li>{@link #ensureAdminUser()} <strong>不依赖 MQ</strong> 主动拉取 admin Account 兜底创建/修复 admin User 及默认租户所有者成员。</li>
 * </ol>
 *
 * @author sunshixiong
 */
@Component
@RequiredArgsConstructor
public class RoleDataInitializer {

    private static final Logger log = LoggerFactory.getLogger(RoleDataInitializer.class);

    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";
    private static final String ADMIN_ROLE_CODE = "admin";
    private static final String USER_ROLE_CODE = "user";

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final AdminProperties adminProperties;
    private final AccountQueryPort accountsPort;
    private final AccountEventApplicationService accountEventService;
    private final TenantMembershipQuery tenantMembershipQuery;
    private final PlatformTransactionManager transactionManager;

    @Order(10)
    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        tenantMembershipQuery.ensureDefaultTenantExists();
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        TenantContextHolder.runAsTenant(defaultTenantId, () -> {
            seedSystemRoles();
            ensureAdminUser();
        });
    }

    /** 幂等预置系统角色;单独事务,失败不影响下游 ensureAdminUser。 */
    private void seedSystemRoles() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.execute(status -> {
            seedRole(SUPER_ADMIN_ROLE_CODE, "超级管理员",
                    "系统最高权限,可执行平台级运维操作", 0, DataScope.ALL);
            seedRole(ADMIN_ROLE_CODE, "系统管理员",
                    "拥有所有系统管理权限", 1, DataScope.ALL);
            seedRole(USER_ROLE_CODE, "普通用户",
                    "拥有基础查看权限", 2, DataScope.SELF);
            return null;
        });
    }

    private Role seedRole(String roleCode, String roleName, String roleDesc,
                          Integer sortOrder, DataScope dataScope) {
        return roleRepository.findByRoleCode(roleCode).orElseGet(() -> {
            Role role = Role.createSystemRole(roleName, roleCode, roleDesc, sortOrder, dataScope);
            Role saved = roleRepository.save(role);
            log.info("系统角色初始化成功, roleCode: {}, roleName: {}", roleCode, roleName);
            return saved;
        });
    }

    /**
     * 兜底确保 admin User 与默认租户所有者成员存在且持有 super_admin / admin 角色。
     */
    private void ensureAdminUser() {
        String username = adminProperties.getUsername();
        AccountSnapshot snapshot;
        try {
            snapshot = accountsPort.findByUsername(username);
        } catch (NotFoundException ex) {
            log.info("admin Account 尚未在 auth-service 创建, 跳过 User 兜底, username: {}", username);
            return;
        } catch (RuntimeException ex) {
            log.warn("启动期 HTTP 拉取 admin Account 失败, 将依赖 MQ 事件最终一致, username: {}, reason: {}",
                    username, ex.toString());
            return;
        }
        if (userRepository.existsByAccountId(snapshot.accountId())) {
            ensureAdminSystemRolesAssigned(snapshot.accountId());
            return;
        }
        AccountRegisteredMessage message = new AccountRegisteredMessage();
        message.setAccountId(snapshot.accountId());
        message.setUsername(snapshot.username());
        message.setPhone(snapshot.phone());
        accountEventService.onAccountRegistered(message);
        log.info("启动期兜底创建 admin User 完成, username: {}, accountId: {}",
                username, snapshot.accountId());
    }

    /**
     * admin User 已存在但缺 admin / super_admin 系统角色或默认租户成员关系时补救。
     */
    private void ensureAdminSystemRolesAssigned(Long accountId) {
        Set<Long> effectiveRoleIds = new TransactionTemplate(transactionManager).execute(status -> {
            Set<Long> required = new HashSet<>();
            roleRepository.findByRoleCode(SUPER_ADMIN_ROLE_CODE).map(Role::getId).ifPresent(required::add);
            roleRepository.findByRoleCode(ADMIN_ROLE_CODE).map(Role::getId).ifPresent(required::add);
            User user = userRepository.findByAccountId(accountId).orElse(null);
            if (user == null) {
                return Set.of();
            }
            Set<Long> merged = new HashSet<>(user.getRoleIds());
            if (!required.isEmpty() && merged.addAll(required)) {
                user.assignRoles(merged);
                userRepository.save(user);
                log.info("补救为现有 admin User 分配 admin / super_admin 系统角色, accountId: {}", accountId);
            }
            return Set.copyOf(merged);
        });
        if (effectiveRoleIds != null) {
            tenantMembershipQuery.syncDefaultTenantMembership(accountId, effectiveRoleIds, true);
        }
    }
}
