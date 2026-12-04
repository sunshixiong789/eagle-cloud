package com.eagle.auth.core.application.support;

import com.eagle.auth.core.application.service.BlacklistApplicationService;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.common.exception.AppException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BlacklistCheckerTest {

    @Mock
    BlacklistApplicationService blacklist;
    @InjectMocks
    BlacklistChecker checker;

    @Test
    @DisplayName("IP 在黑名单 -> 抛出 IP_BLACKLISTED")
    void checkLogin_ipBlacklisted() {
        when(blacklist.isBlacklisted(BlacklistType.IP, "1.2.3.4")).thenReturn(true);

        AppException ex = assertThrows(AppException.class,
                () -> checker.checkLogin("alice", null, "1.2.3.4", null));
        assertEquals(AuthErrorCode.IP_BLACKLISTED.getCode(), ex.getErrorCode().getCode());
    }

    @Test
    @DisplayName("ACCOUNT_ID 在黑名单 -> 抛出 IDENTITY_BLACKLISTED")
    void checkLogin_accountIdBlacklisted() {
        when(blacklist.isBlacklisted(BlacklistType.ACCOUNT_ID, "42")).thenReturn(true);

        AppException ex = assertThrows(AppException.class,
                () -> checker.checkLogin(null, null, null, 42L));
        assertEquals(AuthErrorCode.IDENTITY_BLACKLISTED.getCode(), ex.getErrorCode().getCode());
    }

    @Test
    @DisplayName("注册手机号在黑名单 -> 抛出 IDENTITY_BLACKLISTED")
    void checkRegister_phoneBlacklisted() {
        when(blacklist.isBlacklisted(BlacklistType.PHONE, "13800138000")).thenReturn(true);

        AppException ex = assertThrows(AppException.class,
                () -> checker.checkRegister("13800138000", null, null));
        assertEquals(AuthErrorCode.IDENTITY_BLACKLISTED.getCode(), ex.getErrorCode().getCode());
    }

    @Test
    @DisplayName("微信 OPENID 在黑名单 -> 抛出 IDENTITY_BLACKLISTED")
    void checkWechat_openidBlacklisted() {
        when(blacklist.isBlacklisted(BlacklistType.OPENID, "wx-openid")).thenReturn(true);

        AppException ex = assertThrows(AppException.class,
                () -> checker.checkWechat("wx-openid", null));
        assertEquals(AuthErrorCode.IDENTITY_BLACKLISTED.getCode(), ex.getErrorCode().getCode());
    }

    @Test
    @DisplayName("全部维度均未命中 -> 放行")
    void checkAll_pass() {
        assertDoesNotThrow(() -> checker.checkLogin("alice", "13800138000", "1.2.3.4", 42L));
        assertDoesNotThrow(() -> checker.checkRegister("13800138000", "a@b.com", "1.2.3.4"));
        assertDoesNotThrow(() -> checker.checkWechat("wx-openid", "1.2.3.4"));
        assertDoesNotThrow(() -> checker.checkApple("apple-sub", "1.2.3.4"));
    }
}
