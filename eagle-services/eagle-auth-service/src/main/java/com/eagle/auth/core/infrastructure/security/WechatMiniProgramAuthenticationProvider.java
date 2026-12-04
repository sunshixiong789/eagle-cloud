package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.application.service.WechatWebUserApplicationService;
import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.WechatChannel;
import com.eagle.auth.core.domain.service.WechatService;
import com.eagle.auth.core.domain.service.WechatService.WechatUserInfo;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.stereotype.Component;

/**
 * 微信小程序登录认证提供者（grant_type = wechat_mini_program）。
 *
 * <p>首次登录根据已校验的第三方身份创建独立账号。
 *
 * @author sunshixiong
 */
@Component
public class WechatMiniProgramAuthenticationProvider
        extends AbstractCustomGrantAuthenticationProvider {

    private final WechatService wechatService;
    private final WechatWebUserApplicationService wechatWebUserApplicationService;
    private final BlacklistChecker blacklistChecker;

    public WechatMiniProgramAuthenticationProvider(
            OAuth2AuthorizationService authorizationService,
            OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator,
            UserDetailsService userDetailsService,
            WechatService wechatService,
            WechatWebUserApplicationService wechatWebUserApplicationService,
            BlacklistChecker blacklistChecker) {
        super(authorizationService, tokenGenerator, userDetailsService);
        this.wechatService = wechatService;
        this.wechatWebUserApplicationService = wechatWebUserApplicationService;
        this.blacklistChecker = blacklistChecker;
    }

    @Override
    protected AuthorizationGrantType grantType() {
        return WechatMiniProgramAuthenticationToken.WECHAT_MINI_PROGRAM;
    }

    @Override
    protected Class<? extends Authentication> authenticationTokenClass() {
        return WechatMiniProgramAuthenticationToken.class;
    }

    @Override
    protected Account authenticateGrant(Authentication authentication) {
        WechatMiniProgramAuthenticationToken authToken =
                (WechatMiniProgramAuthenticationToken) authentication;
        WechatUserInfo info = wechatService.getUserInfo(authToken.getCode());
        blacklistChecker.checkWechat(info.openid(), ClientIpHolder.get());
        return wechatWebUserApplicationService.findOrCreateWechatAccount(
                WechatChannel.MINI_PROGRAM, info.openid(), info.unionid(), null, null);
    }
}
