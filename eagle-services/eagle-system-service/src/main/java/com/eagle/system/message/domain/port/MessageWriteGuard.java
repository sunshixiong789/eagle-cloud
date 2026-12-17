package com.eagle.system.message.domain.port;

/** 消息变更的租户可用性约束。 */
public interface MessageWriteGuard {

    /** 锁定本次写入所属的目标租户，不可用时抛出业务异常。 */
    void requireWritable();
}
