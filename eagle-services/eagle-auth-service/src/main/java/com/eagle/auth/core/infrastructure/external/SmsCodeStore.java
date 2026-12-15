package com.eagle.auth.core.infrastructure.external;

/** 跨实例共享短信验证状态，存储故障由调用方明确处理，不回退到本机。 */
interface SmsCodeStore {

    /** 为手机号 phone 预留发送窗口并保存 code，attempt 标识本次发送，已限流时返回 false。 */
    boolean reserve(String phone, String code, String attempt);

    /** 发送失败后只撤销手机号 phone 对应的 attempt，保留后续发送。 */
    void cancel(String phone, String attempt);

    /** 原子校验手机号 phone 的 code，仅首次匹配返回 true。 */
    boolean consume(String phone, String code);
}
