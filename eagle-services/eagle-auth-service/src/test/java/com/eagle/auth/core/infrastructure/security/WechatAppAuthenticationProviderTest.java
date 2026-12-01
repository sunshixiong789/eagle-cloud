package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.application.service.WechatWebUserApplicationService;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.model.enums.WechatChannel;
import com.eagle.auth.core.domain.service.WechatWebService;
import com.eagle.auth.core.domain.service.WechatWebService.WechatWebUserInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WechatAppAuthenticationProviderTest {

    private WechatWebService wechatWebService;
    private WechatWebUserApplicationService wechatWebUserApplicationService;
    private BlacklistChecker blacklistChecker;
    private WechatAppAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        wechatWebService = mock(WechatWebService.class);
        wechatWebUserApplicationService = mock(WechatWebUserApplicationService.class);
        blacklistChecker = mock(BlacklistChecker.class);
        provider = new WechatAppAuthenticationProvider(
                mock(OAuth2AuthorizationService.class),
                mock(OAuth2TokenGenerator.class),
                mock(UserDetailsService.class),
                wechatWebService, wechatWebUserApplicationService, blacklistChecker);
    }

    private WechatAppAuthenticationToken token() {
        return new WechatAppAuthenticationToken("app-code",
                new TestingAuthenticationToken("eagleApp", null), Map.of());
    }

    private WechatWebUserInfo info() {
        return new WechatWebUserInfo("oid-1", "uid-1", "Nick", "https://a.png", "app");
    }

    @Test
    @DisplayName("openid/unionid 命中 → 直登")
    void boundIdentityLogsInDirectly() {
        Account existing = Account.create("phone-user", Account.DISABLED_PASSWORD, "13800138000", ProfileHints.EMPTY);
        when(wechatWebService.exchangeAppCode("app-code")).thenReturn(info());
        when(wechatWebUserApplicationService.findOrCreateWechatAccount(WechatChannel.APP, "oid-1", "uid-1", "Nick", "https://a.png"))
                .thenReturn(existing);

        Account result = provider.authenticateGrant(token());

        assertSame(existing, result);
    }
}
