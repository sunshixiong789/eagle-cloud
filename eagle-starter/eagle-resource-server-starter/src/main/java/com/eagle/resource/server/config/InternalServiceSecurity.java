package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.context.NullSecurityContextRepository;

import java.time.Instant;

/** 内部链只接受指定调用方的服务凭证，各接收服务按端点声明所需 scope。 */
public final class InternalServiceSecurity {

    private InternalServiceSecurity() {
    }

    public static HttpSecurity configure(HttpSecurity http, JwtDecoder decoder,
            String issuer, String audience, String clientId) throws Exception {
        JwtIssuerValidator issuerValidator = new JwtIssuerValidator(issuer);
        JwtDecoder serviceDecoder = token -> {
            // 复用业务服务的签名、时间和撤销校验，再校验本次调用的双方身份。
            Jwt jwt = decoder.decode(token);
            if (issuerValidator.validate(jwt).hasErrors() || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(Instant.now())
                    || jwt.getAudience() == null || !jwt.getAudience().contains(audience)
                    || !clientId.equals(jwt.getSubject())
                    || !SecurityConstants.SERVICE_TOKEN.equals(jwt.getClaim(SecurityConstants.TOKEN_USE))) {
                throw new BadJwtException("Invalid internal service access token");
            }
            return jwt;
        };

        return http.securityMatcher("/internal/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new BearerTokenAuthenticationEntryPoint()))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.decoder(serviceDecoder)))
                .addFilterAfter(new TenantContextFilter(), BearerTokenAuthenticationFilter.class);
    }
}
