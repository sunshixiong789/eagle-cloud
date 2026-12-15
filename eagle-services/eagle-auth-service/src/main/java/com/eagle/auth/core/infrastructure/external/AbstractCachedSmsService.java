package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.util.LogMask;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.service.SmsService;
import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * 验证码型短信服务的共享骨架。
 *
 * <p>承载与服务商无关的通用逻辑：6 位验证码生成、共享缓存（5 分钟过期）、
 * 同号 60 秒频率限制、校验后失效。子类只需实现 {@link #doSend(String, String)}
 * 负责真正调用云服务商 API（阿里云 / 腾讯云 / 自建网关 …）。
 *
 * @author sunshixiong
 */
@Slf4j
public abstract class AbstractCachedSmsService implements SmsService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SmsCodeStore store;

    protected AbstractCachedSmsService(SmsCodeStore store) {
        this.store = store;
    }

    @Override
    public void sendCode(String phone) {
        String attempt = UUID.randomUUID().toString();
        String code = generateCode();
        if (!store.reserve(phone, code, attempt)) {
            throw AuthErrorCode.SMS_RATE_LIMIT.toServiceException();
        }
        try {
            doSend(phone, code);
        } catch (RuntimeException ex) {
            try {
                store.cancel(phone, attempt);
            } catch (RuntimeException cleanupFailure) {
                ex.addSuppressed(cleanupFailure);
            }
            throw ex;
        }
        log.debug("sms sent: phone={}", LogMask.phone(phone));
    }

    @Override
    public boolean verifyCode(String phone, String code) {
        return phone != null && code != null && store.consume(phone, code);
    }

    protected abstract void doSend(String phone, String code);

    private String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1000000));
    }
}
