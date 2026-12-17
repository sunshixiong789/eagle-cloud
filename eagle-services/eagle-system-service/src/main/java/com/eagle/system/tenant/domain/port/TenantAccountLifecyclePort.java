package com.eagle.system.tenant.domain.port;

/** 在成员写入事务中与账号注销串行化，防止迟到的写入恢复已清理的成员关系。 */
public interface TenantAccountLifecyclePort {

    /**
     * 在获取租户行锁之前锁定账号生命周期，持锁至当前事务结束。
     * 持锁核对本地注册投影，尚未同步时由调用方等待注册成功后重试。
     *
     * @param accountId 不可复用的认证账号 ID
     * @throws com.eagle.common.exception.NotFoundException 账号无效、尚未同步或已经注销
     */
    void lockForMembership(long accountId);
}
