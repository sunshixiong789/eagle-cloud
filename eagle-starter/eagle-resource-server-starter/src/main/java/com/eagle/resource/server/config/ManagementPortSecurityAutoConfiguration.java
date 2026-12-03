package com.eagle.resource.server.config;

import org.springframework.boot.actuate.autoconfigure.web.server.ManagementPortType;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 独立管理端口（{@code management.server.port != server.port}）下的 Actuator 安全过滤链自动配置。
 *
 * <p>排列在 {@link ResourceServerAutoConfiguration} 之后，确保默认资源服务器过滤链上的
 * {@code @ConditionalOnMissingBean(SecurityFilterChain.class)} 不会因管理端口安全链先注册而失效。
 * 当配置了独立的管理端口时，放行管理端口上的 {@code health}、{@code info}、{@code prometheus}
 * 端点供容器探针与内网采集器抓取，并显式拒绝其余未放行管理端点。
 *
 * @author eagle
 */
@AutoConfiguration(after = ResourceServerAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({HttpSecurity.class, SecurityFilterChain.class, EndpointRequest.class, ManagementPortType.class})
@Conditional(ManagementPortSecurityAutoConfiguration.OnDifferentManagementPortCondition.class)
public class ManagementPortSecurityAutoConfiguration {

    /**
     * 独立管理端口专用的无状态 Actuator 安全过滤链。
     *
     * @param http HttpSecurity
     * @return SecurityFilterChain
     * @throws Exception Spring Security 构建异常
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    @ConditionalOnMissingBean(name = "managementPortSecurityFilterChain")
    public SecurityFilterChain managementPortSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(EndpointRequest.toAnyEndpoint())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(EndpointRequest.to("health", "info", "prometheus")).permitAll()
                        .anyRequest().denyAll())
                .build();
    }

    /**
     * 仅在 {@code management.server.port} 与业务端口不同（{@link ManagementPortType#DIFFERENT}）时匹配。
     */
    static final class OnDifferentManagementPortCondition extends SpringBootCondition {

        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            ManagementPortType portType = ManagementPortType.get(context.getEnvironment());
            boolean different = portType == ManagementPortType.DIFFERENT;
            return new ConditionOutcome(different, "ManagementPortType is " + portType);
        }
    }
}
