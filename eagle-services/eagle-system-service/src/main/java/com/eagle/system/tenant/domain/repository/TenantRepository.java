package com.eagle.system.tenant.domain.repository;

import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 租户聚合根仓储接口。
 */
@Repository
public interface TenantRepository extends JpaRepository<Tenant, Long>, JpaSpecificationExecutor<Tenant> {

    /**
     * 幂等写入默认租户种子；并发初始化时由租户编码唯一约束协调。
     *
     * @param tenantId 默认租户编码
     */
    @Modifying
    @Query(value = """
            insert into sys_tenant (tenant_id, name, status, create_time, version)
            values (:tenantId, '默认租户', 'ACTIVE', current_timestamp, 0)
            on conflict do nothing
            """, nativeQuery = true)
    void insertDefaultIfAbsent(@Param("tenantId") String tenantId);

    /**
     * 按租户业务编码查询租户。
     *
     * @param tenantId 租户编码
     * @return 租户聚合根（如存在）
     */
    Optional<Tenant> findByTenantId(String tenantId);

    /**
     * 按租户业务编码查询租户并施加悲观写锁（{@code SELECT ... FOR UPDATE}）。
     *
     * <p>作为租户级不变性（成员配额、最后一名活跃 Owner 保护及租户可用性变更）的串行化锚点，
     * 防止并发事务修改不同成员行产生写偏斜（write skew）。
     *
     * @param tenantId 租户编码
     * @return 已加行级写锁的租户聚合根（如存在）
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Tenant t WHERE t.tenantId = :tenantId")
    Optional<Tenant> findByTenantIdForUpdate(@Param("tenantId") String tenantId);

    /**
     * 按业务编码共享锁定租户，允许并行业务写入，阻止生命周期变更直至事务结束。
     * @param tenantId 目标租户编码
     * @return 当前租户，不存在时为空
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM Tenant t WHERE t.tenantId = :tenantId")
    Optional<Tenant> findByTenantIdForShare(@Param("tenantId") String tenantId);

    /**
     * 判断指定租户编码是否已存在。
     *
     * @param tenantId 租户编码
     * @return 存在返回 {@code true}
     */
    boolean existsByTenantId(String tenantId);

    /**
     * 判断自定义域名是否已被占用。
     *
     * @param domain 自定义域名
     * @return 已被占用返回 {@code true}
     */
    boolean existsByDomain(String domain);

    /**
     * 判断自定义域名是否被其他租户占用。
     *
     * @param domain   自定义域名
     * @param tenantId 排除的当前租户编码
     * @return 被其他租户占用返回 {@code true}
     */
    boolean existsByDomainAndTenantIdNot(String domain, String tenantId);

    /**
     * 按租户状态查询租户列表。
     *
     * @param status 租户状态
     * @return 符合条件的租户列表
     */
    List<Tenant> findByStatus(TenantStatus status);

    /**
     * 批量按租户编码查询租户列表。
     *
     * @param tenantIds 租户编码集合
     * @return 租户列表
     */
    List<Tenant> findByTenantIdIn(Collection<String> tenantIds);
}
