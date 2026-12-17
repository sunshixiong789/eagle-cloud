package com.eagle.system.tenant.domain.repository;

import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 租户成员聚合根仓储接口。
 */
@Repository
public interface TenantMemberRepository extends JpaRepository<TenantMember, Long>, JpaSpecificationExecutor<TenantMember> {

    /**
     * 查询指定租户下某账号的成员记录。
     *
     * @param tenantId  租户 ID
     * @param accountId 认证账号 ID
     * @return 租户成员记录（如存在）
     */
    Optional<TenantMember> findByTenantIdAndAccountId(String tenantId, Long accountId);

    /**
     * 查询指定租户下某账号的成员记录并预加载角色 ID 集合。
     *
     * @param tenantId  租户 ID
     * @param accountId 认证账号 ID
     * @return 含角色集合的租户成员记录（如存在）
     */
    @Query("SELECT DISTINCT m FROM TenantMember m LEFT JOIN FETCH m.roleIds "
            + "WHERE m.tenantId = :tenantId AND m.accountId = :accountId")
    Optional<TenantMember> findByTenantIdAndAccountIdWithRoles(
            @Param("tenantId") String tenantId,
            @Param("accountId") Long accountId);

    /**
     * 判断指定账号是否已是目标租户成员。
     *
     * @param tenantId  租户 ID
     * @param accountId 认证账号 ID
     * @return 已存在返回 {@code true}
     */
    boolean existsByTenantIdAndAccountId(String tenantId, Long accountId);

    /**
     * 统计指定租户下某状态的成员数量。
     *
     * @param tenantId 租户 ID
     * @param status   成员状态
     * @return 成员数量
     */
    long countByTenantIdAndStatus(String tenantId, TenantMemberStatus status);

    /**
     * 统计指定租户下处于启用状态的拥有者数量。
     *
     * @param tenantId 租户 ID
     * @param status   成员状态
     * @return 拥有者数量
     */
    long countByTenantIdAndOwnerTrueAndStatus(String tenantId, TenantMemberStatus status);

    /**
     * 查询指定账号在所有租户下处于目标状态的成员列表。
     *
     * @param accountId 认证账号 ID
     * @param status    成员状态
     * @return 成员列表
     */
    List<TenantMember> findByAccountIdAndStatus(Long accountId, TenantMemberStatus status);

    /**
     * 查询指定账号在所有租户下处于目标状态的成员列表并预加载角色 ID 集合。
     *
     * @param accountId 认证账号 ID
     * @param status    成员状态
     * @return 含角色集合的成员列表
     */
    @Query("SELECT DISTINCT m FROM TenantMember m LEFT JOIN FETCH m.roleIds "
            + "WHERE m.accountId = :accountId AND m.status = :status")
    List<TenantMember> findByAccountIdAndStatusWithRoles(
            @Param("accountId") Long accountId,
            @Param("status") TenantMemberStatus status);

    /**
     * 分页查询指定租户下的全部成员记录。
     *
     * @param tenantId 租户 ID
     * @param pageable 分页参数
     * @return 租户成员分页结果
     */
    Page<TenantMember> findByTenantId(String tenantId, Pageable pageable);

    /**
     * 按租户编码升序查询指定账号关联的全部租户编码（不加载实体，避免提前污染一级缓存）。
     *
     * @param accountId 认证账号 ID
     * @return 按字典序升序排列的去重租户编码列表
     */
    @Query("SELECT DISTINCT m.tenantId FROM TenantMember m WHERE m.accountId = :accountId ORDER BY m.tenantId ASC")
    List<String> findDistinctTenantIdsByAccountId(@Param("accountId") Long accountId);

    /**
     * 删除指定账号在全部租户下的成员关系（账号注销时使用）。
     *
     * @param accountId 认证账号 ID
     */
    void deleteByAccountId(Long accountId);

    /**
     * 查询指定租户下处于目标状态的全部成员账号 ID 列表。
     *
     * @param tenantId 租户 ID
     * @param status   成员状态
     * @return 账号 ID 列表
     */
    @Query("SELECT m.accountId FROM TenantMember m WHERE m.tenantId = :tenantId AND m.status = :status")
    List<Long> findAccountIdsByTenantIdAndStatus(
            @Param("tenantId") String tenantId,
            @Param("status") TenantMemberStatus status);

    /**
     * 批量查询指定租户下若干账号处于目标状态的成员记录并预加载角色 ID 集合。
     *
     * @param tenantId   租户 ID
     * @param accountIds 账号 ID 集合
     * @param status     成员状态
     * @return 含角色集合的成员列表
     */
    @Query("SELECT DISTINCT m FROM TenantMember m LEFT JOIN FETCH m.roleIds "
            + "WHERE m.tenantId = :tenantId AND m.accountId IN :accountIds AND m.status = :status")
    List<TenantMember> findByTenantIdAndAccountIdInAndStatusWithRoles(
            @Param("tenantId") String tenantId,
            @Param("accountIds") Collection<Long> accountIds,
            @Param("status") TenantMemberStatus status);

    /**
     * 查询指定租户下持有某角色的处于目标状态的成员账号 ID 列表。
     *
     * @param tenantId 租户 ID
     * @param status   成员状态
     * @param roleId   角色 ID
     * @return 账号 ID 列表
     */
    @Query("SELECT DISTINCT m.accountId FROM TenantMember m JOIN m.roleIds r "
            + "WHERE m.tenantId = :tenantId AND m.status = :status AND r = :roleId")
    List<Long> findAccountIdsByTenantIdAndStatusAndRoleId(
            @Param("tenantId") String tenantId,
            @Param("status") TenantMemberStatus status,
            @Param("roleId") Long roleId);

    /** 查询所有成员对角色的引用，包括暂时停用但可恢复的成员。 */
    @Query("SELECT COUNT(m) > 0 FROM TenantMember m JOIN m.roleIds r WHERE m.tenantId = :tenantId AND r = :roleId")
    boolean referencesRole(@Param("tenantId") String tenantId, @Param("roleId") Long roleId);
}
