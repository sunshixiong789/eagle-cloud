package com.eagle.encrypt.config;

import com.eagle.encrypt.converter.EncryptedStringConverter;
import com.eagle.encrypt.properties.EncryptProperties;
import com.eagle.encrypt.service.AesEncryptionService;
import com.eagle.encrypt.service.EncryptionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * 字段级加密自动配置。
 *
 * <p>引入 starter 即自动装配 {@link EncryptedStringConverter}；仅当配置了非空的
 * {@code eagle.encrypt.secret-key} 或 {@code eagle.encrypt.keys.*} 时注册
 * {@link EncryptionService} Bean（AES-256-GCM）。
 *
 * <p>未配置密钥时 {@link EncryptedStringConverter} 默认拒绝静默明文落库；
 * 开发期如需透明模式，需显式开启 {@code eagle.encrypt.allow-plaintext-fallback=true}。
 *
 * @author eagle
 */
@AutoConfiguration
@EnableConfigurationProperties(EncryptProperties.class)
public class EagleEncryptAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @Conditional(OnNonBlankSecretKeyCondition.class)
    public EncryptionService encryptionService(EncryptProperties properties) {
        return new AesEncryptionService(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public EncryptedStringConverter encryptedStringConverter(
            ObjectProvider<EncryptionService> encryptionServiceProvider,
            EncryptProperties properties) {
        return new EncryptedStringConverter(encryptionServiceProvider.getIfAvailable(), properties);
    }

    /**
     * 密钥非空白时才匹配（支持 {@code secret-key} 与多版本 {@code keys.*}）。
     * 容器编排常以 {@code VAR=${VAR:-}} 注入空串环境变量，空串必须与未配置等同。
     */
    static class OnNonBlankSecretKeyCondition extends SpringBootCondition {

        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            EncryptProperties properties = Binder.get(context.getEnvironment())
                    .bind("eagle.encrypt", EncryptProperties.class)
                    .orElseGet(EncryptProperties::new);
            if (properties.hasAnyKey()) {
                return ConditionOutcome.match("eagle.encrypt 已配置可用密钥");
            }
            return ConditionOutcome.noMatch("eagle.encrypt.secret-key 与 keys 均未配置或为空，加密服务不启用");
        }
    }
}
