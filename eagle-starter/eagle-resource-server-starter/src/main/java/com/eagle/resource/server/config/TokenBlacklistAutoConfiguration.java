package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * 为默认 {@code jwtDecoder} Bean 自动增强 Redis 撤销黑名单校验。
 *
 * @author eagle
 */
@AutoConfiguration
@ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
@ConditionalOnProperty(
        prefix = "eagle.resource-server.token-blacklist",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
@EnableConfigurationProperties(ResourceServerProperties.class)
public class TokenBlacklistAutoConfiguration {

    private static final String JWT_DECODER_BEAN_NAME = "jwtDecoder";

    @Bean
    public static BeanPostProcessor tokenBlacklistJwtDecoderPostProcessor(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<ResourceServerProperties> propertiesProvider) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                if (JWT_DECODER_BEAN_NAME.equals(beanName)
                        && bean instanceof JwtDecoder decoder
                        && !(bean instanceof RevocationAwareJwtDecoder)) {
                    ResourceServerProperties properties = propertiesProvider.getIfAvailable(ResourceServerProperties::new);
                    return new BlacklistCheckingJwtDecoder(
                            decoder, redisTemplateProvider, properties.getTokenBlacklist());
                }
                return bean;
            }
        };
    }
}
