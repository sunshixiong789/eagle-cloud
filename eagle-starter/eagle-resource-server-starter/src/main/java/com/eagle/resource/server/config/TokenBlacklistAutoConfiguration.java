package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.Set;

/**
 * 为资源服务器的 JWT 解码器添加 Redis 撤销检查。
 *
 * <p>类路径存在 {@link StringRedisTemplate} 时自动装配；若容器中无 {@link StringRedisTemplate} Bean，
 * {@link BlacklistCheckingJwtDecoder} 将自动透传底层 {@link JwtDecoder}。
 *
 * @author eagle
 */
@AutoConfiguration
@ConditionalOnClass(name = "org.springframework.data.redis.core.StringRedisTemplate")
@EnableConfigurationProperties(ResourceServerProperties.class)
public class TokenBlacklistAutoConfiguration {

    // Boot 按密钥来源命名默认解码器。显式列出以免装饰 Apple 等外部身份提供方的解码器。
    private static final Set<String> RESOURCE_DECODER_NAMES = Set.of(
            "jwtDecoder", "jwtDecoderByJwkKeySetUri", "jwtDecoderByIssuerUri", "jwtDecoderByPublicKeyValue");

    @Bean
    public static BeanPostProcessor tokenBlacklistJwtDecoderPostProcessor(
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            ObjectProvider<ResourceServerProperties> propertiesProvider) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                if (RESOURCE_DECODER_NAMES.contains(beanName)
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
