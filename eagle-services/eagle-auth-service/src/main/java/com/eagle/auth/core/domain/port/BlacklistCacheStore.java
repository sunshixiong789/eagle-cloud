package com.eagle.auth.core.domain.port;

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

    /** 仅描述缓存副本，不作为规则生效或失效的依据。 */
    enum Membership { PRESENT, ABSENT, UNKNOWN }

    /**
     * 查询缓存副本以决定是否修复，不能据此跳过权威查询。
     *
     * @param type  黑名单维度类型
     * @param value 黑名单目标值
     * @return 返回集合状态，读失败或无有效结果时返回 {@code UNKNOWN}
     */
    Membership membership(BlacklistType type, String value);
}
