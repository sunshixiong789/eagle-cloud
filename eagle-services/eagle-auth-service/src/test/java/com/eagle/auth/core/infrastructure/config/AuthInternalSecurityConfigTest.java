package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.resource.server.config.ResourceServerAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthInternalSecurityConfigTest {

    private static final String ISSUER = "https://issuer.example";

    private final BlacklistAwareJwtDecoder decoder = mock(BlacklistAwareJwtDecoder.class);
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ResourceServerAutoConfiguration.class))
            .withUserConfiguration(AuthInternalSecurityConfig.class)
            .withBean(BlacklistAwareJwtDecoder.class, () -> decoder)
            .withBean("appleJwtDecoder", JwtDecoder.class, () -> mock(JwtDecoder.class))
            .withBean(OAuthServerProperties.class, () -> {
                var properties = new OAuthServerProperties();
                properties.setIssuer(ISSUER);
                return properties;
            });

    @Test
    @DisplayName("Auth 分别检查账号、黑名单、在线会话的读取和撤销权限")
    void shouldRequireTheScopeOfEachInternalOperation() {
        runner.run(context -> {
            FilterChainProxy chain = context.getBean(FilterChainProxy.class);
            for (String scope : List.of("accounts.read", "blacklist.read", "sessions.read", "sessions.revoke")) {
                when(decoder.decode(scope)).thenReturn(serviceJwt(scope));
            }
            assertThat(status(chain, "GET", "/internal/accounts/42", "accounts.read")).isEqualTo(204);
            assertThat(status(chain, "GET", "/internal/accounts/count", "accounts.read")).isEqualTo(204);
            assertThat(status(chain, "GET", "/internal/accounts/by-username/alice", "accounts.read")).isEqualTo(204);
            assertThat(status(chain, "POST", "/internal/accounts/batch", "accounts.read")).isEqualTo(204);
            assertThat(status(chain, "POST", "/internal/accounts/by-phones", "accounts.read")).isEqualTo(204);
            assertThat(status(chain, "GET", "/internal/account-blacklist/42", "accounts.read")).isEqualTo(403);
            assertThat(status(chain, "GET", "/internal/account-blacklist/42", "blacklist.read")).isEqualTo(204);
            assertThat(status(chain, "POST", "/internal/account-blacklist/batch", "accounts.read")).isEqualTo(403);
            assertThat(status(chain, "POST", "/internal/account-blacklist/batch", "blacklist.read")).isEqualTo(204);
            for (String endpoint : java.util.List.of("page", "count", "belongs")) {
                assertThat(status(chain, "GET", "/internal/online-users/" + endpoint, "sessions.read")).isEqualTo(204);
                assertThat(status(chain, "GET", "/internal/online-users/" + endpoint, "accounts.read")).isEqualTo(403);
            }
            assertThat(status(chain, "GET", "/internal/online-users", "sessions.read")).isEqualTo(204);
            assertThat(status(chain, "GET", "/internal/online-users/by-account/42", "sessions.read")).isEqualTo(204);
            for (String path : List.of("/internal/online-users/online-account-ids",
                    "/internal/online-users/tenant-account-ids")) {
                assertThat(status(chain, "POST", path, "sessions.read")).isEqualTo(204);
                assertThat(status(chain, "POST", path, "accounts.read")).isEqualTo(403);
            }
            assertThat(status(chain, "DELETE", "/internal/online-users/jti", "sessions.read")).isEqualTo(403);
            assertThat(status(chain, "DELETE", "/internal/online-users/jti", "sessions.revoke")).isEqualTo(204);
            assertThat(status(chain, "GET", "/internal/online-users", "sessions.revoke")).isEqualTo(403);
            assertThat(status(chain, "GET", "/internal/accounts/new-operation", "accounts.read")).isEqualTo(403);
        });
    }

    @Test
    @DisplayName("登录会话和旧令牌不能访问内部端点，撤销的 JWT 返回 Bearer 401")
    void shouldIgnoreTheLoginSessionAndRespectRevocation() {
        runner.run(context -> {
            FilterChainProxy chain = context.getBean(FilterChainProxy.class);
            when(decoder.decode("revoked")).thenThrow(new BadJwtException("revoked"));
            assertThat(status(chain, "GET", "/internal/online-users", null)).isEqualTo(401);
            assertThat(status(chain, "GET", "/internal/online-users", "revoked")).isEqualTo(401);
        });
    }

    private static Jwt serviceJwt(String scope) {
        return Jwt.withTokenValue(scope).header("alg", "RS256").issuer(ISSUER)
                .subject("system-to-auth").audience(List.of("auth")).expiresAt(Instant.now().plusSeconds(300))
                .claim("token_use", "service").claim("scope", scope).build();
    }

    private static int status(FilterChainProxy chain, String method, String path, String token) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        var sessionAuth = new TestingAuthenticationToken("admin", null, "ROLE_admin", "SCOPE_sessions.read");
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(sessionAuth));
        request.addHeader("X-Internal-Token", "retired-test-token");
        request.addHeader("Accept", "text/html");
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        var response = new MockHttpServletResponse();
        chain.doFilter(request, response, (req, res) -> response.setStatus(204));
        if (response.getStatus() == 401) {
            assertThat(response.getHeader("WWW-Authenticate")).startsWith("Bearer");
            assertThat(response.getRedirectedUrl()).isNull();
        }
        return response.getStatus();
    }
}
