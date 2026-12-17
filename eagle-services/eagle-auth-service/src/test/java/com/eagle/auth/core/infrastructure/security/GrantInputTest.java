package com.eagle.auth.core.infrastructure.security;

import com.eagle.common.exception.DomainException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationConverter;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GrantInputTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("短信、微信和 Apple 只消费本授权类型，拒绝缺失、空白凭据和缺少客户端的请求")
    void shouldRejectIncompleteCredentialsWhenConvertingCustomGrants() {
        checkGrant(new SmsCodeAuthenticationConverter(), "sms_code", List.of("phone", "code"));
        checkGrant(new WechatMiniProgramAuthenticationConverter(), "wechat_mini_program", List.of("code"));
        checkGrant(new WechatAppAuthenticationConverter(), "wechat_app", List.of("code"));
        checkGrant(new AppleAppAuthenticationConverter(), "apple_app",
                List.of("identity_token", "authorization_code", "nonce"));
    }

    private void checkGrant(AuthenticationConverter converter, String grant, List<String> fields) {
        SecurityContextHolder.clearContext();
        var request = new MockHttpServletRequest();
        request.setParameter("grant_type", "refresh_token");
        assertThat(converter.convert(request)).isNull();
        request.setParameter("grant_type", grant);
        for (String field : fields) {
            assertThatThrownBy(() -> converter.convert(request)).isInstanceOf(DomainException.class);
            request.setParameter(field, "  ");
            assertThatThrownBy(() -> converter.convert(request)).isInstanceOf(DomainException.class);
            request.setParameter(field, "fixture-" + field);
        }
        assertThatThrownBy(() -> converter.convert(request)).isInstanceOf(OAuth2AuthenticationException.class)
                .extracting(e -> ((OAuth2AuthenticationException) e).getError().getErrorCode()).isEqualTo("invalid_client");
        var client = new TestingAuthenticationToken("client", null, "ROLE_CLIENT");
        SecurityContextHolder.getContext().setAuthentication(client);
        request.setParameter("full_name", "  ");
        var token = (OAuth2AuthorizationGrantAuthenticationToken) converter.convert(request);
        assertThat(token.getGrantType().getValue()).isEqualTo(grant);
        assertThat(token.getPrincipal()).isSameAs(client);
        if (token instanceof AppleAppAuthenticationToken apple) {
            assertThat(apple.getAdditionalParameters()).isEmpty();
            assertThat(apple.getFullName()).isNull();
            request.setParameter("full_name", "  " + "名".repeat(65));
            assertThat(((AppleAppAuthenticationToken) converter.convert(request)).getFullName()).isEqualTo("名".repeat(64));
        } else {
            assertThat(token.getAdditionalParameters()).containsOnlyKeys(fields);
            fields.forEach(field -> assertThat(token.getAdditionalParameters()).containsEntry(field, "fixture-" + field));
        }
    }
}
