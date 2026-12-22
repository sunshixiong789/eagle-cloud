package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.model.enums.MachineClient;
import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.resource.server.config.InternalServiceSecurity;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
public class AuthInternalSecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain authInternalSecurityFilterChain(HttpSecurity http, BlacklistAwareJwtDecoder decoder,
            OAuthServerProperties properties) throws Exception {
        MachineClient caller = MachineClient.SYSTEM_TO_AUTH;
        return InternalServiceSecurity.configure(http, decoder, properties.getIssuer(), caller.getAudience(), caller.getClientId())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/internal/accounts/count",
                                "/internal/accounts/{id:[0-9]+}", "/internal/accounts/by-username/{username}")
                            .hasAuthority("SCOPE_accounts.read")
                        .requestMatchers(HttpMethod.POST, "/internal/accounts/batch", "/internal/accounts/by-phones")
                            .hasAuthority("SCOPE_accounts.read")
                        .requestMatchers(HttpMethod.GET, "/internal/account-blacklist/{id:[0-9]+}")
                            .hasAuthority("SCOPE_blacklist.read")
                        .requestMatchers(HttpMethod.POST, "/internal/account-blacklist/batch")
                            .hasAuthority("SCOPE_blacklist.read")
                        .requestMatchers(HttpMethod.GET, "/internal/online-users", "/internal/online-users/page",
                                "/internal/online-users/count", "/internal/online-users/belongs",
                                "/internal/online-users/by-account/{id:[0-9]+}")
                            .hasAuthority("SCOPE_sessions.read")
                        .requestMatchers(HttpMethod.POST, "/internal/online-users/online-account-ids",
                                "/internal/online-users/tenant-account-ids")
                            .hasAuthority("SCOPE_sessions.read")
                        .requestMatchers(HttpMethod.DELETE, "/internal/online-users/{tokenId}")
                            .hasAuthority("SCOPE_sessions.revoke")
                        .anyRequest().denyAll())
                .build();
    }
}
