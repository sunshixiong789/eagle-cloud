package com.eagle.system.tenant.query;

/** 在调用方的本地写事务中读取并锁定当前目标租户，不修改租户状态。 */
public interface TenantAvailabilityQuery {

    /** 目标租户不可用或未绑定时拒绝写入，缺少外层事务时失败。 */
    void requireWritable();

    /** 后台调度使用，返回持有共享锁的租户是否可写，缺少上下文或事务时失败。 */
    boolean lockAndCheck();

    /** 独占当前租户行直到预留提交，返回已确认可写的租户编码，串行化额度计量。 */
    String lockForReservation();
}
