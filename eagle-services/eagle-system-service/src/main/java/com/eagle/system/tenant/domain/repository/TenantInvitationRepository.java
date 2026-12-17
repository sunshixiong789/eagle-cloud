package com.eagle.system.tenant.domain.repository;

import com.eagle.system.tenant.domain.model.TenantInvitation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

/** 邀请仓储，状态变更均在对应的租户锁内执行。 */
public interface TenantInvitationRepository extends JpaRepository<TenantInvitation, Long> {

    /** 按摘要确定目标租户，不存在返回空。 */
    @Query("select i.tenantId from TenantInvitation i where i.tokenDigest = :digest")
    Optional<String> resolveTenant(String digest);

    /** 按持锁租户与令牌摘要查询，找不到返回空。 */
    Optional<TenantInvitation> findByTenantIdAndTokenDigest(String tenantId, String tokenDigest);

    /** 在指定租户查询待撤销邀请，其他租户的 ID 返回空。 */
    Optional<TenantInvitation> findByTenantIdAndId(String tenantId, Long id);
}
