package com.eagle.auth.core.domain.model.enums;

/**
 * 黑名单类型枚举
 *
 * @author sunshixiong
 */
public enum BlacklistType {
    /**
     * 账号 ID（值为 Long 字符串）
     */
    ACCOUNT_ID,
    /**
     * 手机号
     */
    PHONE,
    /**
     * 邮箱
     */
    EMAIL,
    /**
     * IP 地址
     */
    IP,
    /**
     * 微信 openid
     */
    OPENID,
    /**
     * 历史淘宝 openUid，仅用于读取和清理已有记录。
     */
    TAOBAO_OPENID,
    /**
     * Apple identity token subject
     */
    APPLE_SUBJECT
}
