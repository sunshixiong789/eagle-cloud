package com.eagle.auth.core.infrastructure.cache;

import com.eagle.auth.core.domain.model.enums.BlacklistType;

/**
 * 黑名单 Redis 缓存读写抽象
 *
 * @author sunshixiong
 */
public interface BlacklistCacheStore {

    /**
     * 将黑名单条目写入缓存集合；缓存异常由实现记录告警日志降级，不中断主流程。
     *
     * @param type  黑名单维度类型
     * @param value 黑名单目标值
     */
    void add(BlacklistType type, String value);

    /**
     * 从缓存集合移除黑名单条目；缓存异常由实现记录告警日志降级，不中断主流程。
     *
     * @param type  黑名单维度类型
     * @param value 黑名单目标值
     */
    void remove(BlacklistType type, String value);

    /**
     * 判断黑名单条目是否命中缓存。
     *
     * @param type  黑名单维度类型
     * @param value 黑名单目标值
     * @return 命中缓存时返回 {@code true}；未命中或缓存异常时返回 {@code false} 以便回退数据库查询
     */
    boolean isMember(BlacklistType type, String value);
}
