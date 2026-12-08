package com.eagle.redis.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.config.Config;
import org.redisson.spring.starter.RedissonAutoConfigurationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Redisson 空白凭据归一化自动装配")
class RedissonBlankCredentialAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RedissonBlankCredentialAutoConfiguration.class));

    @Test
    @DisplayName("空串或纯空白 username/password 应归一化为 null，已有非空凭据与原 null 保持不变")
    void shouldNormalizeBlankCredentialsWhilePreservingNonBlankAndNull() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(RedissonAutoConfigurationCustomizer.class);
            RedissonAutoConfigurationCustomizer customizer =
                    context.getBean("eagleRedissonBlankCredentialCustomizer", RedissonAutoConfigurationCustomizer.class);

            Config emptyStringConfig = new Config();
            emptyStringConfig.setUsername("");
            emptyStringConfig.setPassword("");
            customizer.customize(emptyStringConfig);
            assertThat(emptyStringConfig.getUsername()).isNull();
            assertThat(emptyStringConfig.getPassword()).isNull();

            Config whitespaceConfig = new Config();
            whitespaceConfig.setUsername("   ");
            whitespaceConfig.setPassword("\t ");
            customizer.customize(whitespaceConfig);
            assertThat(whitespaceConfig.getUsername()).isNull();
            assertThat(whitespaceConfig.getPassword()).isNull();

            Config nullConfig = new Config();
            customizer.customize(nullConfig);
            assertThat(nullConfig.getUsername()).isNull();
            assertThat(nullConfig.getPassword()).isNull();

            Config validConfig = new Config();
            validConfig.setUsername("eagle");
            validConfig.setPassword("secret-pass");
            customizer.customize(validConfig);
            assertThat(validConfig.getUsername()).isEqualTo("eagle");
            assertThat(validConfig.getPassword()).isEqualTo("secret-pass");
        });
    }
}
