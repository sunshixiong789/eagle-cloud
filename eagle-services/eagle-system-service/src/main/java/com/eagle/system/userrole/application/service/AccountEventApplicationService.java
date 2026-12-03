package com.eagle.system.userrole.application.service;

import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.infrastructure.config.AdminProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.Set;

/** 统一处理 RabbitMQ 和 HTTP 投递的账号事件，在同一事务中维护生命周期状态和用户副本。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountEventApplicationService {

    /**
     * 系统角色码,与 RoleDataInitializer 中预置的系统角色 roleCode 保持一致。
     */
    private static final String DEFAULT_USER_ROLE_CODE = "user";
    private static final String ADMIN_ROLE_CODE = "admin";
    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";

    private final UserRepository userRepository;
    private final AccountLifecyclePort accountLifecycle;
    private final RoleRepository roleRepository;
    private final CacheManager cacheManager;
    private final AdminProperties adminProperties;

    @Transactional(rollbackFor = Exception.class)
    public void onAccountRegistered(AccountRegisteredMessage event) {
        Long accountId = event.getAccountId();
        String username = event.getUsername();
        if (accountId == null || username == null) {
            log.warn("AccountRegisteredMessage missing required fields, skipped: eventId={}, accountId={}, username={}",
                    event.getEventId(), accountId, username);
            return;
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
        if (event.getNickname() != null || event.getAvatar() != null) {
            profile = new UserProfile(event.getAvatar(), event.getNickname(), null, null, null);
        }
        User user = User.createForAccount(
                accountId, username, event.getPhone(), profile);
        if (event.getEmail() != null) {
            user.updateContact(event.getEmail());
        }
        assignInitialRoles(user, username);
        userRepository.save(user);
        log.info("User created from AccountRegisteredMessage, accountId: {}, username: {}",
                accountId, username);
    }

    /**
     * 为新创建的 User 分配初始角色:
     * <ul>
     *   <li>普通用户 → 仅 user 角色</li>
     *   <li>管理员(username 匹配 {@code eagle.admin.username}) → user + admin + super_admin 三角色,
     *       与 auth-service 的 {@code AdminInitializer} 通过相同环境变量
     *       {@code EAGLE_ADMIN_USERNAME} 联动。该判断把"哪个用户是 admin"的决策点
     *       下沉到事件消费现场,彻底消除启动期跨服务时序依赖。</li>
     * </ul>
     * <p>缺失角色定义时仅 {@code log.warn} 跳过,不抛异常——首次启动时角色 seed 与本消费可能并发,
     * 由 {@code RoleDataInitializer} 在 ApplicationReadyEvent 完成 seed 后,
     * 后续注册事件即可正常匹配,缺失的系统角色亦会被启动期补救逻辑追加。
     */
    private void assignInitialRoles(User user, String username) {
        Set<Long> roleIds = new LinkedHashSet<>();
        roleRepository.findByRoleCode(DEFAULT_USER_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                roleIds::add,
                () -> log.warn("默认普通用户角色 [{}] 不存在, 跳过为新用户分配默认角色, username: {}",
                        DEFAULT_USER_ROLE_CODE, username));
        if (adminProperties.getUsername().equals(username)) {
            roleRepository.findByRoleCode(ADMIN_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                    roleIds::add,
                    () -> log.warn("管理员角色 [{}] 不存在, 跳过为管理员用户分配 admin 角色, username: {}",
                            ADMIN_ROLE_CODE, username));
            roleRepository.findByRoleCode(SUPER_ADMIN_ROLE_CODE).map(Role::getId).ifPresentOrElse(
                    roleIds::add,
                    () -> log.warn("超级管理员角色 [{}] 不存在, 跳过为管理员用户分配 super_admin 角色, username: {}",
                            SUPER_ADMIN_ROLE_CODE, username));
        }
        if (!roleIds.isEmpty()) {
            user.assignRoles(roleIds);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void onAccountDeleted(AccountDeletedMessage event) {
        Long accountId = event.getAccountId();
        if (accountId == null) {
            log.warn("AccountDeletedMessage missing accountId, skipped: eventId={}", event.getEventId());
            return;
        }
        accountLifecycle.lockAndMarkDeleted(accountId);
        userRepository.findByAccountId(accountId).ifPresent(user -> {
            userRepository.delete(user);
            var cache = cacheManager.getCache("USER_NAME");
            if (cache != null) {
                cache.evict(user.getUsername());
            }
            log.info("User deleted from AccountDeletedMessage, accountId: {}",
                    accountId);
        });
    }
}
