package com.eagle.auth.core.infrastructure.persistence;

import com.eagle.auth.core.domain.model.OAuthClient;
import com.eagle.auth.core.domain.repository.OAuthClientRepository;
import com.eagle.auth.core.infrastructure.config.MachineClientProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JpaRegisteredClientRepositoryTest {

    private static final long CLIENT_DATABASE_ID = 1L;
    private static final String CLIENT_ID = "eagleWeb";

    @Mock
    private OAuthClientRepository oAuthClientRepository;

    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    private JpaRegisteredClientRepository repository(String authSecret, String systemSecret) {
        MachineClientProperties properties = new MachineClientProperties();
        properties.setAuthToSystemSecret(authSecret);
        properties.setSystemToAuthSecret(systemSecret);
        return new JpaRegisteredClientRepository(oAuthClientRepository, properties, passwordEncoder);
    }

    @Test
    @DisplayName("两个服务使用独立的 Basic 机密、范围和五分钟令牌")
    void shouldBindMachineClientsToTheirOwnScopesAndSecrets() {
        JpaRegisteredClientRepository repository = repository("test-auth-secret", "test-system-secret");

        RegisteredClient authClient = repository.findByClientId("auth-to-system");
        RegisteredClient systemClient = repository.findByClientId("system-to-auth");
        assertThat(authClient.getScopes()).containsExactlyInAnyOrder("authorization.read", "users.sync");
        assertThat(systemClient.getScopes()).containsExactlyInAnyOrder(
                "accounts.read", "blacklist.read", "sessions.read", "sessions.revoke");
        for (RegisteredClient client : new RegisteredClient[]{authClient, systemClient}) {
            assertThat(repository.findById(client.getId())).isSameAs(client);
            assertThat(client.getAuthorizationGrantTypes()).containsExactly(AuthorizationGrantType.CLIENT_CREDENTIALS);
            assertThat(client.getClientAuthenticationMethods()).containsExactly(ClientAuthenticationMethod.CLIENT_SECRET_BASIC);
            assertThat(client.getTokenSettings().getAccessTokenTimeToLive()).isEqualTo(Duration.ofMinutes(5));
            assertThat(client.getClientSecret()).startsWith("$2");
        }

        var provider = new ClientSecretAuthenticationProvider(repository, mock(OAuth2AuthorizationService.class));
        provider.setPasswordEncoder(passwordEncoder);
        assertThat(provider.authenticate(new OAuth2ClientAuthenticationToken("auth-to-system",
                ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "test-auth-secret", Map.of())).isAuthenticated()).isTrue();
        assertThatThrownBy(() -> provider.authenticate(new OAuth2ClientAuthenticationToken("auth-to-system",
                ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "test-system-secret", Map.of())))
                .isInstanceOf(OAuth2AuthenticationException.class);
        assertThatThrownBy(() -> provider.authenticate(new OAuth2ClientAuthenticationToken("auth-to-system",
                ClientAuthenticationMethod.CLIENT_SECRET_POST, "test-auth-secret", Map.of())))
                .isInstanceOf(OAuth2AuthenticationException.class);
    }

    @Test
    @DisplayName("启动时拒绝缺失或共用的机器凭据")
    void shouldRejectMissingOrSharedSecrets() {
        assertThatThrownBy(() -> repository(" ", "system")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository("auth", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository("same", "same")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("重启轮换密钥后旧机密失效且注册主键稳定")
    void shouldReplaceSecretAndPreserveRegistrationIdentityAfterRotation() {
        RegisteredClient before = repository("old-auth", "system").findByClientId("auth-to-system");
        RegisteredClient after = repository("new-auth", "system").findByClientId("auth-to-system");
        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(passwordEncoder.matches("old-auth", after.getClientSecret())).isFalse();
        assertThat(passwordEncoder.matches("new-auth", after.getClientSecret())).isTrue();
    }

    @Nested
    @DisplayName("findById")
    class FindById {

        @Test
        @DisplayName("AuthorizationReferencesRegistered客户端ID时应查找Registered客户端通过DatabaseID")
        void shouldFindRegisteredClientByDatabaseIdWhenAuthorizationReferencesRegisteredClientId() {
            OAuthClient client = OAuthClient.create(
                    CLIENT_ID,
                    null,
                    "Eagle Web",
                    "none",
                    "authorization_code,refresh_token",
                    "http://127.0.0.1/swagger-ui/oauth2-redirect.html",
                    "openid,profile"
            );
            ReflectionTestUtils.setField(client, "id", CLIENT_DATABASE_ID);
            when(oAuthClientRepository.findById(CLIENT_DATABASE_ID)).thenReturn(Optional.of(client));

            JpaRegisteredClientRepository repository = repository("auth", "system");

            RegisteredClient registeredClient = repository.findById(String.valueOf(CLIENT_DATABASE_ID));

            assertNotNull(registeredClient);
            assertEquals(String.valueOf(CLIENT_DATABASE_ID), registeredClient.getId());
            assertEquals(CLIENT_ID, registeredClient.getClientId());
            assertTrue(registeredClient.getAuthorizationGrantTypes()
                    .contains(AuthorizationGrantType.AUTHORIZATION_CODE));
            verify(oAuthClientRepository).findById(CLIENT_DATABASE_ID);
        }
    }
}
