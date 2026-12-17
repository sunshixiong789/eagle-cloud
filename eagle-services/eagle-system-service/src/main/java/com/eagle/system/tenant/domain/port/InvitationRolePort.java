package com.eagle.system.tenant.domain.port;

/** 邀请的角色白名单由角色所有者检查。 */
public interface InvitationRolePort {

    /** 校验租户与角色 ID，非启用的内置普通角色时拒绝，持锁到成员事务结束。 */
    void requireOrdinaryRole(String tenantId, Long roleId);
}
