package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.util.LogMask;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.service.SmsService;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.time.Duration;

/**
 * 验证码型短信服务的共享骨架。
 *
 * <p>承载与服务商无关的通用逻辑：6 位验证码生成、内存缓存（5 分钟过期）、
 * 同号 60 秒频率限制、校验后失效。子类只需实现 {@link #doSend(String, String)}
 * 负责真正调用云服务商 API（阿里云 / 腾讯云 / 自建网关 …）。
 *
 * @author sunshixiong
 */
@Slf4j
public abstract class AbstractCachedSmsService implements SmsService {

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * 验证码缓存：phone → code，5 分钟过期
     */
    private final Cache<String, String> codeCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5))
            .maximumSize(10000)
            .build();

    /**
     * 发送频率限制缓存：phone → timestamp，60 秒过期
     */
    private final Cache<String, Long> rateLimitCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(60))
            .maximumSize(10000)
            .build();

    @Override
    public void sendCode(String phone) {
        // 原子检查：putIfAbsent 在并发场景下保证同一 phone 60 秒只能进入一次发送流程。
        // 之前 getIfPresent + put 两步存在并发窗口，多线程可能同时通过校验后重复发送。
        long attempt = System.nanoTime();
        Long previous = rateLimitCache.asMap().putIfAbsent(phone, attempt);
        if (previous != null) {
            throw AuthErrorCode.SMS_RATE_LIMIT.toServiceException();
        }

        String code = generateCode();
        codeCache.put(phone, code);
        try {
            doSend(phone, code);
        } catch (RuntimeException ex) {
            codeCache.asMap().remove(phone, code);
            rateLimitCache.asMap().remove(phone, attempt);
            throw ex;
        }
        log.debug("sms sent: phone={}", LogMask.phone(phone));
    }

    @Override
    public boolean verifyCode(String phone, String code) {
        return phone != null && code != null && codeCache.asMap().remove(phone, code);
    }

    protected abstract void doSend(String phone, String code);

    private String generateCode() {
        return String.format("%06d", RANDOM.nextInt(1000000));
    }
}
