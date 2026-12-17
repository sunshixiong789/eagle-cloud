package com.eagle.amqp.support;

/** 损坏死信的持久化隔离端口。 */
@FunctionalInterface
public interface MalformedMessageStore {

    /**
     * 按摘要幂等保存原始字节，事务提交后才允许返回；不可用时抛出异常保留投递。
     * @param fingerprint 队列与消息原文的 SHA-256
     * @param queue 来源死信队列
     * @param payload 仅供受控修复的原始内容，禁止写入日志
     * @return 本次是否首次隔离
     */
    boolean save(String fingerprint, String queue, byte[] payload);
}
