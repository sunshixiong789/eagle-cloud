package com.eagle.auth.core.domain.model.valueobject;

import com.eagle.auth.core.domain.model.enums.FreezeReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

@DisplayName("Auth 值对象语义测试")
class AuthValueObjectTest {

    @Test
    @DisplayName("AccountFreeze 基于值判断相等性")
    void shouldCompareAccountFreezeByValue() {
        LocalDateTime now = LocalDateTime.of(2026, 6, 1, 10, 0);
        LocalDateTime until = now.plusDays(7);
        AccountFreeze a = new AccountFreeze(FreezeReason.OTHER, until, 1L, "admin", "note", now);
        AccountFreeze b = new AccountFreeze(FreezeReason.OTHER, until, 1L, "admin", "note", now);
        AccountFreeze c = new AccountFreeze(FreezeReason.RISK_CONTROL, until, 1L, "admin", "note", now);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
    }

    @Test
    @DisplayName("WechatBinding 不可变更新且基于值判断相等性")
    void shouldCompareWechatBindingByValue() {
        WechatBinding base = WechatBinding.create("open-1", "union-1");
        WechatBinding withWeb = base.withWebOpenid("web-1");
        WechatBinding copyWithSameWeb = base.withWebOpenid("web-1");

        assertEquals(withWeb, copyWithSameWeb);
        assertEquals(withWeb.hashCode(), copyWithSameWeb.hashCode());
        assertNotEquals(base, withWeb);
    }

    @Test
    @DisplayName("AppleBinding 轮换 refreshToken 后返回新值对象并保持值相等语义")
    void shouldCompareAppleBindingByValue() {
        AppleBinding base = AppleBinding.create("sub-1", "cipher-1");
        AppleBinding rotated1 = base.rotateRefreshToken("cipher-2");
        AppleBinding rotated2 = base.rotateRefreshToken("cipher-2");

        assertEquals(rotated1, rotated2);
        assertEquals(rotated1.hashCode(), rotated2.hashCode());
        assertNotEquals(base, rotated1);
    }
}
