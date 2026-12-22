package com.eagle.system.userrole.application.service;

import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.application.query.DataScopeQuery;
import java.util.HashSet;
import com.eagle.audit.annotation.AuditLog;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.command.CreateRoleCommand;
import com.eagle.system.userrole.application.command.RoleSearchQuery;
import com.eagle.system.userrole.application.command.UpdateRoleCommand;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.RoleSpecification;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;


/**
 * 角色应用服务，负责角色的增删改查、启用/禁用及按角色查询用户等用例编排。
 */
@Service
@RequiredArgsConstructor
public class RoleApplicationService implements DataScopeQuery {

    private final RoleRepository roleRepository;
    private final MemberUserReads members;
    private final TenantMembershipQuery tenantMembershipQuery;
    private final RoleWriteGuard writes;

    private final PlatformTransactionManager transactions;

    public Role createRole(CreateRoleCommand command) {
        // 唯一约束可能在提交时才触发，必须在事务边界外区分冲突与其他数据库错误。
        try {
            return java.util.Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                writes.requireWritable();
                return roleRepository.save(Role.create(command.roleName(), command.roleCode(),
                        command.roleDesc(), command.sortOrder()));
            }));
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                        && "23505".equals(violation.getSQLState())
                        && "uk_role_tenant_code".equals(violation.getConstraintName())) {
                    throw SystemErrorCode.ROLE_CODE_EXISTS.toConflictException();
                }
            }
            throw failure;
        }
    }

    @AuditLog(module = "角色管理", action = "更新角色", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public Role updateRole(Long id, UpdateRoleCommand command) {
        writes.requireWritable();
        Role role = findRoleById(id);
        role.updateInfo(
                command.roleName(),
                command.roleDesc(),
                command.sortOrder()
        );

        return roleRepository.save(role);
    }

    @AuditLog(module = "角色管理", action = "删除角色", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        writes.requireWritable();
        Role role = findRoleById(id);
        role.assertDeletable();
        // 成员分配先取得同一租户的排他锁，再校验角色。此处共享锁持续到删除提交。
        if (tenantMembershipQuery.isRoleReferenced(resolveTargetTenantId(), id)) {
            throw SystemErrorCode.ROLE_IN_USE.toConflictException();
        }
        roleRepository.delete(role);
    }

    @Transactional(readOnly = true)
    public Role getRoleById(Long id) {
        return findRoleById(id);
    }

    @Transactional(readOnly = true)
    public Page<Role> listRoles(Pageable pageable) {
        return roleRepository.findAll(pageable);
    }

    /**
     * 条件查询角色（支持名称模糊、标识精确、状态过滤）
     *
     * @param query    查询条件
     * @param pageable 分页参数
     * @return 角色分页结果
     */
    @Transactional(readOnly = true)
    public Page<Role> queryRoles(RoleSearchQuery query, Pageable pageable) {
        Specification<Role> spec = Specification
                .where(RoleSpecification.roleNameLike(query.roleName()))
                .and(RoleSpecification.roleCodeEquals(query.roleCode()))
                .and(RoleSpecification.statusEquals(query.status()));
        return roleRepository.findAll(spec, pageable);
    }

    /**
     * 查询拥有指定角色的用户列表
     *
     * @param roleId   角色 ID
     * @param pageable 分页参数
     * @return 用户分页结果
     */
    @Transactional(readOnly = true)
    public Page<User> getUsersByRoleId(Long roleId, Pageable pageable) {
        roleRepository.findById(roleId)
                .orElseThrow(SystemErrorCode.ROLE_NOT_FOUND::toNotFoundException);
        String tenantId = resolveTargetTenantId();
        return members.byRole(tenantId, roleId, pageable);
    }

    private String resolveTargetTenantId() {
        if (!TenantRuntime.isEnabled()) {
            return TenantRuntime.getDefaultTenantId();
        }
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenantId;
    }

    @Transactional(rollbackFor = Exception.class)
    public void enableRole(Long id) {
        writes.requireWritable();
        Role role = findRoleById(id);
        role.enable();
        roleRepository.save(role);
    }

    @Transactional(rollbackFor = Exception.class)
    public void disableRole(Long id) {
        writes.requireWritable();
        Role role = findRoleById(id);
        role.disable();
        roleRepository.save(role);
    }

    private Role findRoleById(Long id) {
        return roleRepository.findById(id)
                .orElseThrow(SystemErrorCode.ROLE_NOT_FOUND::toNotFoundException);
    }
    @Transactional
    public void configureScope(Long id, DataScope scope, Set<Long> owners) {
        writes.requireWritable();
        String tenantId = resolveTargetTenantId();
        Role role = findRoleById(id);
        if (!tenantId.equals(role.getTenantId()) || owners.size() > 100 || (!owners.isEmpty()
                && !tenantMembershipQuery.findMemberRoleIdsByAccountIds(tenantId, owners).keySet().containsAll(owners))) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        role.configureScope(scope, owners);
        roleRepository.save(role);
    }

    @Override
    @Transactional(readOnly = true)
    public Scope resolveScope(String tenantId, Long accountId) {
        if (!tenantId.equals(resolveTargetTenantId())) {
            return new Scope(false, Set.of());
        }
        Set<Long> ids = tenantMembershipQuery.findMemberRoleIdsByAccountIds(tenantId, Set.of(accountId))
                .getOrDefault(accountId, Set.of());
        Set<Long> owners = new HashSet<>();
        for (Role role : roleRepository.findAllById(ids)) {
            if (!role.isActive() || !tenantId.equals(role.getTenantId())) {
                continue;
            }
            switch (role.getDataScope()) {
                case ALL -> { return new Scope(true, Set.of()); }
                case SELF -> owners.add(accountId);
                case CUSTOM -> owners.addAll(role.customOwners());
                case DEPT, DEPT_AND_CHILD -> { /* 暂无组织授权来源 */ }
            }
        }
        if (!owners.isEmpty()) {
            var active = tenantMembershipQuery.findMemberRoleIdsByAccountIds(tenantId, owners);
            owners.retainAll(active.keySet());
        }
        return new Scope(false, owners);
    }
}
