package com.eagle.idempotency.annotation;

/**
 * 幂等性控制模式枚举。
 *
 * @author sunshixiong
 */
public enum IdempotencyMode {

    /**
     * Token 模式：客户端预先调用 {@code GET /idempotency/token} 获取一次性 Token，
     * 请求时通过 Header 携带，服务端原子性校验并消费该 Token。
     * <p>适用于：下单、支付等需严格防重的写操作。
     */
    TOKEN,

    /**
     * 业务键模式：基于业务唯一标识（如订单号、流水号）通过 SpEL 表达式提取，
     * Redis setNX 保证同一业务键在指定时间窗口内只处理一次。
     * <p>适用于：幂等性要求基于自身业务语义的场景，如消息消费防重。
     */
    BUSINESS_KEY,

    /**
     * 结果缓存模式：以受信主体、租户、方法和令牌占位，参数摘要一致且已完成才回放。
     * 处理中、内容冲突和无法确认的结果返回冲突。仅用于可序列化参数和返回值。
     * 写操作仍须在数据库事务内以业务唯一键防止过期、缓存丢失或重启后再次生效。
     */
    RESULT_CACHE
}
