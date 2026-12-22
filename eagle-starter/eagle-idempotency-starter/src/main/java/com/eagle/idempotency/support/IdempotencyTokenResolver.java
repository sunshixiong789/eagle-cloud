package com.eagle.idempotency.support;

/** 解析当前请求的幂等令牌和受信调用主体。 */
@FunctionalInterface
public interface IdempotencyTokenResolver {

    /**
     * 获取调用主体的稳定标识，未认证或解析器未提供身份时返回空，结果缓存拒绝处理。
     * @return 受信主体标识，不得取自用户可控的普通请求头
     */
    default @org.jspecify.annotations.Nullable String resolveSubject() {
        return null;
    }

    /**
     * 按指定的请求头读取令牌。
     * @param headerName 令牌头名称
     * @return 令牌值，缺失时返回空
     */
    @org.jspecify.annotations.Nullable String resolveToken(String headerName);
}
