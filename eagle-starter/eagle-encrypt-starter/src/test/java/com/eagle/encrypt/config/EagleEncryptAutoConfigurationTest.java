package com.eagle.encrypt.config;

import com.eagle.encrypt.converter.EncryptedStringConverter;
import com.eagle.encrypt.service.EncryptionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link EagleEncryptAutoConfiguration} 装配条件测试。
 *
 * @author eagle
 */
class EagleEncryptAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EagleEncryptAutoConfiguration.class));

    @Test
    @DisplayName("未配置密钥时不注册 EncryptionService，Converter 默认禁止明文透传")
    void noSecretKeyFailsFastInConverterByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(EncryptionService.class);
            assertThat(context).hasSingleBean(EncryptedStringConverter.class);
            EncryptedStringConverter converter = context.getBean(EncryptedStringConverter.class);
            assertThatThrownBy(() -> converter.convertToDatabaseColumn("13800138000"))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    @DisplayName("密钥为空字符串时等同未配置；显式开启 allow-plaintext-fallback 时允许开发期透传")
    void blankSecretKeyWithExplicitFallbackDegradesToTransparentMode() {
        runner.withPropertyValues(
                "eagle.encrypt.secret-key=",
                "eagle.encrypt.allow-plaintext-fallback=true"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(EncryptionService.class);
            EncryptedStringConverter converter = context.getBean(EncryptedStringConverter.class);
            assertThat(converter.convertToDatabaseColumn("13800138000")).isEqualTo("13800138000");
        });
    }

    @Test
    @DisplayName("配置单密钥时注册 EncryptionService 且加解密可逆")
    void secretKeyEnablesEncryption() {
        runner.withPropertyValues("eagle.encrypt.secret-key=unit-test-secret").run(context -> {
            assertThat(context).hasSingleBean(EncryptionService.class);
            EncryptionService service = context.getBean(EncryptionService.class);
            String encrypted = service.encrypt("13800138000");
            assertThat(encrypted).startsWith("enc:gcm:v1:");
            assertThat(service.decrypt(encrypted)).isEqualTo("13800138000");
        });
    }

    @Test
    @DisplayName("通过 keys 密钥环配置多版本密钥时正常装配并按 active-key-id 加密")
    void keyRingEnablesVersionedEncryption() {
        runner.withPropertyValues(
                "eagle.encrypt.active-key-id=v2",
                "eagle.encrypt.keys.v1=old-secret",
                "eagle.encrypt.keys.v2=new-secret"
        ).run(context -> {
            assertThat(context).hasSingleBean(EncryptionService.class);
            EncryptedStringConverter converter = context.getBean(EncryptedStringConverter.class);
            String dbValue = converter.convertToDatabaseColumn("secret-mobile");
            assertThat(dbValue).startsWith("enc:gcm:v2:");
            assertThat(converter.convertToEntityAttribute(dbValue)).isEqualTo("secret-mobile");
        });
    }
}
