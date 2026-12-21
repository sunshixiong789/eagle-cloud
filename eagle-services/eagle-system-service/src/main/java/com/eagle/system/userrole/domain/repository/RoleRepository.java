package com.eagle.system.userrole.domain.repository;

import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 角色 Repository
 *
 * @author sunshixiong
 */
@Repository
public interface RoleRepository extends JpaRepository<Role, Long>, JpaSpecificationExecutor<Role> {

    /**
     * 通过角色标识查找角色
     *
     * @param roleCode 角色标识
     * @return 角色实体
     */
    Optional<Role> findByRoleCode(String roleCode);

    /**
     * 检查角色标识是否已存在
     *
     * @param roleCode 角色标识
     * @return 是否存在
     */
    boolean existsByRoleCode(String roleCode);

    /**
     * 统计指定状态的角色数
     *
     * @param status 角色状态
     * @return 角色数量
     */
    @Query("SELECT COUNT(r) FROM Role r WHERE r.status = :status")
    Long countByStatus(@Param("status") RoleStatus status);

    /** 在成员写事务内按目标租户锁定启用的角色，返回实际匹配的编码，缺失或停用项不返回。 */
    @Query(value = """
            SELECT role_code FROM sys_role
            WHERE tenant_id = :tenant AND id IN (:ids) AND status = 'NORMAL'
            ORDER BY id FOR UPDATE
            """, nativeQuery = true)
    List<String> lockActiveCodes(@Param("tenant") String tenant, @Param("ids") Set<Long> ids);
}
