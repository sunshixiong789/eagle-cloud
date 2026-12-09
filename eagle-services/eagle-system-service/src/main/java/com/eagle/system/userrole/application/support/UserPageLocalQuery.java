package com.eagle.system.userrole.application.support;

import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 用户分页的本地只读数据库查询器。
 *
 * <p>将 JPA 分页、延迟角色集合加载与角色元数据读取收敛在短只读事务内完成，
 * 以便应用服务在释放数据库连接后再发起跨服务 HTTP 聚合查询。</p>
 */
@Component
@RequiredArgsConstructor
public class UserPageLocalQuery {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    /**
     * 本地分页快照，包含分页结果、按列表下标对齐的角色 ID 集合以及角色实体映射。
     *
     * @param page           用户分页结果
     * @param roleIdsByIndex 与 {@code page.getContent()} 下标对齐的不可变角色 ID 集合列表
     * @param rolesById      本页涉及的角色 ID 到角色实体映射
     */
    public record LocalUserPage(
            Page<User> page,
            List<Set<Long>> roleIdsByIndex,
            Map<Long, Role> rolesById) {
    }

    /**
     * 在短只读事务内加载当前页用户及其角色数据。
     *
     * @param spec     查询条件
     * @param pageable 分页与排序参数
     * @return 脱离持久态依赖后的本地分页快照
     */
    @Transactional(readOnly = true)
    public LocalUserPage loadPage(Specification<User> spec, Pageable pageable) {
        Page<User> page = userRepository.findAll(spec, pageable);
        if (page.isEmpty()) {
            return new LocalUserPage(page, List.of(), Map.of());
        }
        List<User> users = page.getContent();
        List<Set<Long>> roleIdsByIndex = new ArrayList<>(users.size());
        Set<Long> allRoleIds = new LinkedHashSet<>();
        for (User user : users) {
            // 在只读事务内触发 @BatchSize 初始化，并复制为不可变集合避免脱离 Session 后访问延迟集合。
            Set<Long> userRoleIds = Set.copyOf(user.getRoleIds());
            roleIdsByIndex.add(userRoleIds);
            allRoleIds.addAll(userRoleIds);
        }
        return new LocalUserPage(page, roleIdsByIndex, loadRolesById(allRoleIds));
    }

    /**
     * 在短只读事务内加载当前租户成员分页及租户角色分配数据。
     *
     * @param spec             查询条件（已包含当前租户成员筛选）
     * @param pageable         分页与排序参数
     * @param memberRoleLoader 批量按账号 ID 加载当前租户角色 ID 集合的函数
     * @return 脱离持久态依赖后的本地分页快照
     */
    @Transactional(readOnly = true)
    public LocalUserPage loadTenantPage(Specification<User> spec,
                                        Pageable pageable,
                                        Function<Collection<Long>, Map<Long, Set<Long>>> memberRoleLoader) {
        Page<User> page = userRepository.findAll(spec, pageable);
        if (page.isEmpty()) {
            return new LocalUserPage(page, List.of(), Map.of());
        }
        List<User> users = page.getContent();
        Set<Long> accountIds = new LinkedHashSet<>(users.size());
        for (User user : users) {
            if (user.getAccountId() != null) {
                accountIds.add(user.getAccountId());
            }
        }
        Map<Long, Set<Long>> roleIdsByAccount = accountIds.isEmpty() ? Map.of() : memberRoleLoader.apply(accountIds);
        List<Set<Long>> roleIdsByIndex = new ArrayList<>(users.size());
        Set<Long> allRoleIds = new LinkedHashSet<>();
        for (User user : users) {
            Set<Long> userRoleIds = user.getAccountId() != null
                    ? Set.copyOf(roleIdsByAccount.getOrDefault(user.getAccountId(), Set.of()))
                    : Set.of();
            roleIdsByIndex.add(userRoleIds);
            allRoleIds.addAll(userRoleIds);
        }
        return new LocalUserPage(page, roleIdsByIndex, loadRolesById(allRoleIds));
    }

    private Map<Long, Role> loadRolesById(Set<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Role> result = new LinkedHashMap<>();
        for (Role role : roleRepository.findAllById(roleIds)) {
            if (role.getId() != null) {
                result.putIfAbsent(role.getId(), role);
            }
        }
        return result;
    }
}
