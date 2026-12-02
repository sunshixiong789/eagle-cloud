package com.eagle.system.base.infrastructure.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.config.ResourceServerAutoConfiguration;
import com.eagle.resource.server.util.SecurityUtils;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.FilterChainProxy;

import java.time.Instant;
import java.util.Date;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class SystemSecurityConfigTest {

    private static final String ISSUER = "https://issuer.example";
    private static final String READ_PATH = "/internal/authorization/42";
    private static RSAKey signingKey;

    @BeforeAll
    static void createKey() throws Exception {
        signingKey = new RSAKeyGenerator(2048).generate();
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(SystemSecurityConfig.class)
            .withConfiguration(AutoConfigurations.of(ResourceServerAutoConfiguration.class))
            .withBean(OAuth2ResourceServerProperties.class, () -> {
                var properties = new OAuth2ResourceServerProperties();
                properties.getJwt().setIssuerUri(ISSUER);
                return properties;
            })
            .withBean(JwtDecoder.class, () -> {
                try {
                    return NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey()).build();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });

    @Test
    @DisplayName("System 按调用方和 scope 开放内部路由，未声明的方法和路由一律拒绝")
    void shouldAuthorizeOnlyKnownInternalOperations() {
        runner.run(context -> {
            FilterChainProxy chain = context.getBean(FilterChainProxy.class);
            String read = token(claims -> {});
            String sync = token(claims -> claims.claim("scope", "users.sync"));
            assertThat(status(chain, "GET", READ_PATH, read)).isEqualTo(204);
            assertThat(status(chain, "POST", "/internal/users/from-account", read)).isEqualTo(403);
            assertThat(status(chain, "POST", "/internal/users/from-account", sync)).isEqualTo(204);
            assertThat(status(chain, "DELETE", "/internal/users/from-account/42", sync)).isEqualTo(204);
            assertThat(status(chain, "POST", READ_PATH, read)).isEqualTo(403);
            assertThat(status(chain, "GET", "/internal/unknown", read)).isEqualTo(403);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.claim("scope", null)))).isEqualTo(403);
        });
    }

    @Test
    @DisplayName("内部接口拒绝旧请求头、用户 JWT、签名错误或声明不匹配的服务 JWT")
    void shouldRejectTokensOutsideTheServiceBoundary() {
        runner.run(context -> {
            FilterChainProxy chain = context.getBean(FilterChainProxy.class);
            assertThat(status(chain, "GET", READ_PATH, null)).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.claim("token_use", null)))).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.audience("auth")))).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.issuer(ISSUER + "/other")))).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.subject("system-to-auth")))).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims -> claims.expirationTime(null)))).isEqualTo(401);
            assertThat(status(chain, "GET", READ_PATH, token(claims ->
                    claims.expirationTime(Date.from(Instant.now().minusSeconds(5)))))).isEqualTo(401);
            String wrongSignature = sign(new RSAKeyGenerator(2048).generate(), claims -> {});
            assertThat(status(chain, "GET", READ_PATH, wrongSignature)).isEqualTo(401);
        });
    }

    @Test
    @DisplayName("普通接口继续接受用户身份，服务 JWT 无法作为已登录用户")
    void shouldKeepTheUserFilterChain() {
        runner.run(context -> {
            FilterChainProxy chain = context.getBean(FilterChainProxy.class);
            assertThat(status(chain, "GET", "/public/example", null)).isEqualTo(204);
            assertThat(status(chain, "GET", "/me", null)).isEqualTo(401);
            assertThat(status(chain, "GET", "/me", token(claims -> {}))).isEqualTo(401);
            String user = token(claims -> claims.subject("alice").claim("token_use", null)
                    .claim(SecurityConstants.DETAILS_USERNAME, "alice"));
            assertThat(status(chain, "GET", "/me", user)).isEqualTo(204);
        });
    }

    private static int status(FilterChainProxy chain, String method, String path, String token) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        request.addHeader("X-Internal-Token", "retired-test-token");
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        var response = new MockHttpServletResponse();
        chain.doFilter(request, response, (req, res) -> {
            if (path.startsWith("/internal/")) {
                assertThat(SecurityUtils.getCurrentUser()).isNull();
            }
            response.setStatus(204);
        });
        assertThat(request.getSession(false)).isNull();
        return response.getStatus();
    }

    private static String token(Consumer<JWTClaimsSet.Builder> customize) throws Exception {
        return sign(signingKey, customize);
    }

    private static String sign(RSAKey key, Consumer<JWTClaimsSet.Builder> customize) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject("auth-to-system").audience("system")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .claim("token_use", "service").claim("scope", "authorization.read");
        customize.accept(claims);
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }
}
