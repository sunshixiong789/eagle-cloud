package com.eagle.system.tenant.domain.repository;

import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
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
     * 按租户业务编码查询租户。
     *
     * @param tenantId 租户编码
     * @return 租户聚合根（如存在）
     */
    Optional<Tenant> findByTenantId(String tenantId);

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
