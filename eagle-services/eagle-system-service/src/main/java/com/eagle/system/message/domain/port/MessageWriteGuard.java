package com.eagle.system.message.domain.port;

/** 消息变更的租户可用性约束。 */
public interface MessageWriteGuard {

    /** 锁定本次写入所属的目标租户，不可用时抛出业务异常。 */
    void requireWritable();

    /**
     * 锁定当前租户并区分可写、暂时不可用和永久关闭，供后台预约任务按状态收口。
     *
     * @return 当前租户写入状态
     */
    default State lockAndCheck() {
        requireWritable();
        return State.WRITABLE;
    }

    /** 租户写入状态枚举。 */
    enum State { WRITABLE, PAUSED, CLOSED }
}
