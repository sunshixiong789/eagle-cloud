package com.eagle.system.userrole.domain.port;

/** 为同一认证账号的注册与删除投递提供事务内串行化及删除标记。 */
public interface AccountLifecyclePort {

    /**
     * 锁定指定账号的状态直至调用方事务结束。
     *
     * @param accountId 不可复用的认证账号 ID
     * @return 是否已收到该账号的删除事件
     */
    boolean lockAndCheckDeleted(long accountId);

    /**
     * 在调用方事务中锁定并标记账号已删除，即使用户副本尚未创建。
     *
     * @param accountId 不可复用的认证账号 ID
     */
    void lockAndMarkDeleted(long accountId);
}
