package com.eagle.system.file.domain.port;

/** 文件变更的租户可用性约束。 */
public interface FileWriteGuard {

    /** 锁定本次写入所属的目标租户，不可用时抛出业务异常。 */
    void requireWritable();

    /** 锁定当前租户并区分可写、暂时不可用和永久关闭，缺少上下文或事务时失败。 */
    State lockAndCheck();

    enum State { WRITABLE, PAUSED, CLOSED }

    /** 独占目标租户以核算预留，返回可写租户编码，不可用时抛出业务异常。 */
    String lockForReservation();
}
