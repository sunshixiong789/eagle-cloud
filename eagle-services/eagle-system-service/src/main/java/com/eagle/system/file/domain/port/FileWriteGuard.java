package com.eagle.system.file.domain.port;

/** 文件变更的租户可用性约束。 */
public interface FileWriteGuard {

    /** 锁定本次写入所属的目标租户，不可用时抛出业务异常。 */
    void requireWritable();

    /** 发布和恢复时持锁检查可用性，返回 false 时暂存任务继续保留。 */
    boolean lockAndCheck();

    /** 独占目标租户以核算预留，返回可写租户编码，不可用时抛出业务异常。 */
    String lockForReservation();
}
