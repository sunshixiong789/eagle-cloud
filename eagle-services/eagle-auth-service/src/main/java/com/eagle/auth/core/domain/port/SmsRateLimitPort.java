package com.eagle.auth.core.domain.port;

import org.jspecify.annotations.Nullable;

/**
 * 短信发送频控端口。
 *
 * <p>隔离应用服务对底层 Redis 限流器实现的依赖，在发送短信前按客户端 IP 进行配额校验与计数。
 *
 * @author sunshixiong
 */
public interface SmsRateLimitPort {

    /**
     * 检查并消耗一次短信发送配额；超过限制时抛出限流异常。
     *
     * @param ip 客户端 IP，为 {@code null} 或空白时跳过 IP 级限流
     */
    void checkAndIncrement(@Nullable String ip);
}
