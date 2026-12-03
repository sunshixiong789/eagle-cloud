package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.security.JwtKeyProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.env.MockEnvironment;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link OAuth2TokenConfig} 密钥加载校验测试。
 */
@DisplayName("OAuth2TokenConfig")
class OAuth2TokenConfigTest {

    @Test
    @DisplayName("prod 环境使用 ClassPathResource 密钥库时快速失败")
    void shouldRejectClasspathKeystoreInProd() {
        JwtKeyProperties properties = new JwtKeyProperties();
        properties.setKeystoreLocation(new ClassPathResource("jwt-keystore.p12"));
        properties.setKeystorePassword("ignored");
        OAuth2TokenConfig config = new OAuth2TokenConfig(properties);

        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        prodEnv.setActiveProfiles("prod");

        assertThatThrownBy(() -> config.jwkSource(prodEnv))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("EAGLE_JWT_KEYSTORE_LOCATION");
    }

    @Test
    @DisplayName("prod 环境加载外部 FileSystemResource 密钥库成功")
    void shouldLoadExternalFileKeystoreInProd(@TempDir Path tempDir) throws Exception {
        Path keyStore = generateKeyStore(tempDir, "test-pass");
        JwtKeyProperties properties = new JwtKeyProperties();
        properties.setKeystoreLocation(new FileSystemResource(keyStore));
        properties.setKeystorePassword("test-pass");
        OAuth2TokenConfig config = new OAuth2TokenConfig(properties);

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        assertThat(config.jwkSource(prodEnv)).isNotNull();
    }

    @Test
    @DisplayName("非 prod 环境允许加载外部或 classpath 密钥库")
    void shouldAllowKeystoreInDev(@TempDir Path tempDir) throws Exception {
        Path keyStore = generateKeyStore(tempDir, "dev-pass");
        JwtKeyProperties properties = new JwtKeyProperties();
        properties.setKeystoreLocation(new FileSystemResource(keyStore));
        properties.setKeystorePassword("dev-pass");
        OAuth2TokenConfig config = new OAuth2TokenConfig(properties);

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");

        assertThat(config.jwkSource(devEnv)).isNotNull();
    }

    private static Path generateKeyStore(Path dir, String password) throws Exception {
        Path keyStore = dir.resolve("jwt-test.p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        ProcessBuilder pb = new ProcessBuilder(
                keytool.toString(),
                "-genkeypair",
                "-alias", "eagle-jwt",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "1",
                "-storetype", "PKCS12",
                "-keystore", keyStore.toString(),
                "-storepass", password,
                "-dname", "CN=Eagle Test",
                "-noprompt");
        Process process = pb.start();
        if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("生成测试密钥库失败");
        }
        return keyStore;
    }
}
