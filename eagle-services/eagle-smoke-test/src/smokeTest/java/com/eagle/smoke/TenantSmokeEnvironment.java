package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 两种部署共用的租户验收入口和隔离测试凭据。 */
abstract class TenantSmokeEnvironment implements AutoCloseable {

    final String keyStorePassword = UUID.randomUUID().toString();
    final String adminPassword = UUID.randomUUID().toString();

    abstract void start(Path workDir) throws IOException, InterruptedException;

    abstract URI gateway();

    abstract List<String> applicationLogs();

    abstract Connection systemDatabase() throws SQLException;

    @Override
    public abstract void close();

    final String adminPassword() {
        return adminPassword;
    }

    final Path generateKeyStore(Path workDir) throws IOException, InterruptedException {
        Path keyStore = workDir.resolve("jwt.p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var command = new ProcessBuilder(keytool.toString(), "-genkeypair", "-alias", "eagle-jwt",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "1", "-storetype", "PKCS12",
                "-keystore", keyStore.toString(), "-storepass:env", "SMOKE_KEYSTORE_PASSWORD", "-dname", "CN=Eagle CI", "-noprompt");
        command.environment().put("SMOKE_KEYSTORE_PASSWORD", keyStorePassword);
        command.inheritIO();
        var process = command.start();
        try {
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IllegalStateException("创建冒烟测试的签名密钥失败");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return keyStore;
    }

    static Path requiredPath(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("缺少冒烟测试系统属性: " + property);
        }
        return Path.of(value);
    }

    static URI endpoint(GenericContainer<?> container, int port) {
        return URI.create("http://" + container.getHost() + ":" + container.getMappedPort(port));
    }
}
