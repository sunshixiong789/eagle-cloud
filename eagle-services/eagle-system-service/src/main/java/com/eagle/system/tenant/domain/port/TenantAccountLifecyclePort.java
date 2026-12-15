package com.eagle.system.tenant.domain.port;

/** 在成员写入事务中与账号注销串行化，防止迟到的写入恢复已清理的成员关系。 */
public interface TenantAccountLifecyclePort {

    /**
     * 在获取租户行锁之前锁定账号生命周期，持锁至当前事务结束。
     * 仅排除已确认注销的账号，尚未同步注册资料的账号沿用原有处理方式。
     *
     * @param accountId 不可复用的认证账号 ID
     * @throws com.eagle.common.exception.NotFoundException 本地已记录账号注销
     */
    void lockForMembership(long accountId);
}
