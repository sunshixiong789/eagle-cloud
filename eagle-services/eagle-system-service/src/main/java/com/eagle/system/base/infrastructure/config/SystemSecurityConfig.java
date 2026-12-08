package com.eagle.system.base.infrastructure.config;

import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.resource.server.config.InternalServiceSecurity;
import com.eagle.resource.server.config.ResourceServerSecurityConfig;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Objects;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
public class SystemSecurityConfig {

    @Bean
    @Order(0)
    SecurityFilterChain systemInternalSecurityFilterChain(HttpSecurity http, JwtDecoder decoder,
            OAuth2ResourceServerProperties properties) throws Exception {
        String issuerUri = Objects.requireNonNull(properties.getJwt().getIssuerUri(),
                "spring.security.oauth2.resourceserver.jwt.issuer-uri must not be null");
        return InternalServiceSecurity.configure(http, decoder, issuerUri, "system", "auth-to-system")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/internal/authorization/{id:[0-9]+}")
                            .hasAuthority("SCOPE_authorization.read")
                        .requestMatchers(HttpMethod.POST, "/internal/users/from-account")
                            .hasAuthority("SCOPE_users.sync")
                        .requestMatchers(HttpMethod.DELETE, "/internal/users/from-account/{id:[0-9]+}")
                            .hasAuthority("SCOPE_users.sync")
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    SecurityFilterChain systemUserSecurityFilterChain(HttpSecurity http, ResourceServerSecurityConfig defaults,
            EagleJwtAuthenticationConverter converter) throws Exception {
        return defaults.userSecurityFilterChain(http, converter);
    }
}
