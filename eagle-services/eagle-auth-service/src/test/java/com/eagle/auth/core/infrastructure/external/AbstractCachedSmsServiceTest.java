package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.exception.ServiceException;
import com.eagle.auth.core.domain.AuthErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 60 秒 putIfAbsent 频控、验证码缓存 hit/miss、校验后失效。
 */
@DisplayName("AbstractCachedSmsService")
class AbstractCachedSmsServiceTest {

    private TestSmsService sms;

    @BeforeEach
    void setUp() {
        sms = new TestSmsService(new FakeSmsCodeStore());
    }

    @Test
    @DisplayName("频率限制内Window")
    void rateLimitWithinWindow() {
        sms.sendCode("13800138000");
        assertEquals(1, sms.sendCount.get());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> sms.sendCode("13800138000"));
        assertEquals(AuthErrorCode.SMS_RATE_LIMIT, ex.getErrorCode());
        assertEquals(1, sms.sendCount.get(), "provider should not be called again within window");
    }

    @Test
    @DisplayName("验证Once")
    void verifyOnce() {
        sms.sendCode("13800138000");
        String code = sms.lastCode;
        assertTrue(sms.verifyCode("13800138000", code));
        assertFalse(sms.verifyCode("13800138000", code),
                "the same code can not be reused after a successful verify");
    }

    @Test
    @DisplayName("验证未命中")
    void verifyMiss() {
        sms.sendCode("13800138000");
        assertFalse(sms.verifyCode("13800138000", "wrong"));
        assertFalse(sms.verifyCode("13900139000", sms.lastCode));
    }

    @Test
    @DisplayName("不同PhonesAreIndependent")
    void differentPhonesAreIndependent() {
        sms.sendCode("13800138000");
        sms.sendCode("13900139000");
        assertEquals(2, sms.sendCount.get());
    }

    @Test
    @DisplayName("不同实例共享手机号频控和一次性验证码")
    void shouldConsumeOnceWhenInstancesShareState() {
        var store = new FakeSmsCodeStore();
        var a = new TestSmsService(store);
        var b = new TestSmsService(store);
        a.sendCode("13800138000");
        assertThrows(ServiceException.class, () -> b.sendCode("13800138000"));
        assertTrue(b.verifyCode("13800138000", a.lastCode));
        assertFalse(a.verifyCode("13800138000", a.lastCode));
    }

    private static final class TestSmsService extends AbstractCachedSmsService {
        TestSmsService(SmsCodeStore store) {
            super(store);
        }

        final AtomicInteger sendCount = new AtomicInteger();
        volatile String lastCode;

        @Override
        protected void doSend(String phone, String code) {
            sendCount.incrementAndGet();
            this.lastCode = code;
        }

    }
}
