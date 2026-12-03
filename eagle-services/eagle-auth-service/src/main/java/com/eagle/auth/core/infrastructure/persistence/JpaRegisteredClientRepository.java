package com.eagle.auth.core.infrastructure.persistence;

import com.eagle.auth.core.domain.model.OAuthClient;
import com.eagle.auth.core.domain.model.enums.MachineClient;
import com.eagle.auth.core.domain.repository.OAuthClientRepository;
import com.eagle.auth.core.infrastructure.config.MachineClientProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 基于 JPA 的 RegisteredClientRepository 实现
 * <p>
 * 普通客户端来自 {@link OAuthClient}，两个内部服务客户端在启动时从配置注册，
 * 凭据与授权范围由部署管理。
 *
 * @author sunshixiong
 */
@Component
public class JpaRegisteredClientRepository implements RegisteredClientRepository {

    private static final Logger log = LoggerFactory.getLogger(JpaRegisteredClientRepository.class);

    private final OAuthClientRepository oAuthClientRepository;
    private final Map<String, RegisteredClient> machineClients;

    public JpaRegisteredClientRepository(OAuthClientRepository oAuthClientRepository,
                                         MachineClientProperties secrets,
                                         PasswordEncoder passwordEncoder) {
        this.oAuthClientRepository = oAuthClientRepository;
        Assert.hasText(secrets.getAuthToSystemSecret(), "auth-to-system client secret is required");
        Assert.hasText(secrets.getSystemToAuthSecret(), "system-to-auth client secret is required");
        Assert.isTrue(!secrets.getAuthToSystemSecret().equals(secrets.getSystemToAuthSecret()),
                "machine clients require distinct secrets");
        RegisteredClient auth = registerMachineClient(MachineClient.AUTH_TO_SYSTEM,
                passwordEncoder.encode(secrets.getAuthToSystemSecret()));
        RegisteredClient system = registerMachineClient(MachineClient.SYSTEM_TO_AUTH,
                passwordEncoder.encode(secrets.getSystemToAuthSecret()));
        this.machineClients = Map.of(auth.getClientId(), auth, system.getClientId(), system);
    }

    private static RegisteredClient registerMachineClient(MachineClient policy, String encodedSecret) {
        // 固定注册主键让 JDBC 授权记录可跨实例回读，启动时即可给初始化任务签发服务令牌。
        return RegisteredClient.withId(policy.getClientId())
                .clientId(policy.getClientId())
                .clientSecret(encodedSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scopes(scopes -> scopes.addAll(policy.getScopes()))
                .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(Duration.ofMinutes(5)).build())
                .build();
    }

    @Override
    public void save(RegisteredClient registeredClient) {
        Assert.isTrue(!machineClients.containsKey(registeredClient.getClientId()),
                "machine client registrations are managed through configuration");
        OAuthClient existing = oAuthClientRepository.findByClientId(registeredClient.getClientId())
                .orElse(null);

        if (existing != null) {
            existing.updateInfo(
                    registeredClient.getClientName(),
                    registeredClient.getClientSecret(),
                    toMethodsString(registeredClient),
                    toGrantTypesString(registeredClient),
                    String.join(",", registeredClient.getRedirectUris()),
                    String.join(",", registeredClient.getScopes())
            );
            oAuthClientRepository.save(existing);
        } else {
            OAuthClient client = OAuthClient.create(
                    registeredClient.getClientId(),
                    registeredClient.getClientSecret(),
                    registeredClient.getClientName(),
                    toMethodsString(registeredClient),
                    toGrantTypesString(registeredClient),
                    String.join(",", registeredClient.getRedirectUris()),
                    String.join(",", registeredClient.getScopes())
            );
            TokenSettings tokenSettings = registeredClient.getTokenSettings();
            client.updateTokenSettings(
                    tokenSettings.getAccessTokenTimeToLive().getSeconds(),
                    tokenSettings.getRefreshTokenTimeToLive().getSeconds()
            );
            ClientSettings clientSettings = registeredClient.getClientSettings();
            client.updateClientSettings(
                    clientSettings.isRequireProofKey(),
                    clientSettings.isRequireAuthorizationConsent()
            );
            oAuthClientRepository.save(client);
        }
        log.info("OAuth2 客户端已保存, clientId: {}", registeredClient.getClientId());
    }

    @Override
    public @org.jspecify.annotations.Nullable RegisteredClient findById(String id) {
        RegisteredClient machine = machineClients.get(id);
        if (machine != null) {
            return machine;
        }
        try {
            RegisteredClient registeredClient = oAuthClientRepository.findById(Long.valueOf(id))
                    .filter(client -> !machineClients.containsKey(client.getClientId()))
                    .filter(OAuthClient::getEnabled)
                    .map(this::toRegisteredClient)
                    .orElse(null);
            if (registeredClient != null) {
                return registeredClient;
            }
        } catch (NumberFormatException ex) {
            log.debug("RegisteredClient id is not a numeric database id, fallback to clientId lookup: {}", id);
        }

        return oAuthClientRepository.findByClientId(id)
                .filter(OAuthClient::getEnabled)
                .map(this::toRegisteredClient)
                .orElse(null);
    }

    @Override
    public @org.jspecify.annotations.Nullable RegisteredClient findByClientId(String clientId) {
        RegisteredClient machine = machineClients.get(clientId);
        if (machine != null) {
            return machine;
        }
        return oAuthClientRepository.findByClientId(clientId)
                .filter(OAuthClient::getEnabled)
                .map(this::toRegisteredClient)
                .orElse(null);
    }

    /**
     * 将 JPA 实体转换为 Spring RegisteredClient
     */
    private RegisteredClient toRegisteredClient(OAuthClient entity) {
        RegisteredClient.Builder builder = RegisteredClient
                .withId(entity.getId().toString())
                .clientId(entity.getClientId())
                .clientName(entity.getClientName())
                .clientIdIssuedAt(entity.getClientIdIssuedAt());

        if (entity.getClientSecret() != null && !entity.getClientSecret().isBlank()) {
            builder.clientSecret(entity.getClientSecret());
        }

        // 认证方式
        parseCommaSeparated(entity.getClientAuthenticationMethods())
                .forEach(m -> builder.clientAuthenticationMethod(
                        new ClientAuthenticationMethod(m)));

        // 授权类型
        parseCommaSeparated(entity.getAuthorizationGrantTypes())
                .forEach(g -> builder.authorizationGrantType(
                        new AuthorizationGrantType(g)));

        // 重定向 URI
        if (entity.getRedirectUris() != null && !entity.getRedirectUris().isBlank()) {
            parseCommaSeparated(entity.getRedirectUris())
                    .forEach(builder::redirectUri);
        }

        // OIDC RP-Initiated Logout 回跳 URI 白名单
        if (entity.getPostLogoutRedirectUris() != null
                && !entity.getPostLogoutRedirectUris().isBlank()) {
            parseCommaSeparated(entity.getPostLogoutRedirectUris())
                    .forEach(builder::postLogoutRedirectUri);
        }

        // 授权范围
        if (entity.getScopes() != null && !entity.getScopes().isBlank()) {
            parseCommaSeparated(entity.getScopes())
                    .forEach(builder::scope);
        }

        // Token 设置
        builder.tokenSettings(TokenSettings.builder()
                .accessTokenTimeToLive(Duration.ofSeconds(entity.getAccessTokenTtlSeconds()))
                .refreshTokenTimeToLive(Duration.ofSeconds(entity.getRefreshTokenTtlSeconds()))
                .build());

        // 客户端设置
        builder.clientSettings(ClientSettings.builder()
                .requireProofKey(Boolean.TRUE.equals(entity.getRequireProofKey()))
                .requireAuthorizationConsent(Boolean.TRUE.equals(entity.getRequireAuthorizationConsent()))
                .build());

        return builder.build();
    }

    private List<String> parseCommaSeparated(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String toMethodsString(RegisteredClient client) {
        return client.getClientAuthenticationMethods().stream()
                .map(ClientAuthenticationMethod::getValue)
                .collect(Collectors.joining(","));
    }

    private String toGrantTypesString(RegisteredClient client) {
        return client.getAuthorizationGrantTypes().stream()
                .map(AuthorizationGrantType::getValue)
                .collect(Collectors.joining(","));
    }
}
