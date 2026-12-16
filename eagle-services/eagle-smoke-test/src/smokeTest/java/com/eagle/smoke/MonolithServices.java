package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

final class MonolithServices extends TenantSmokeEnvironment {

    private final Network network = Network.newNetwork();
    private final String password = UUID.randomUUID().toString();
    private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withNetwork(network).withNetworkAliases("postgres")
            .withDatabaseName("eagle_monolith").withUsername("eagle").withPassword(password);
    private final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:8.6.1-alpine"))
            .withNetwork(network).withNetworkAliases("redis")
            .withCommand("redis-server", "--requirepass", password)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));
    private final GenericContainer<?> app = new GenericContainer<>(
            new ImageFromDockerfile("eagle-smoke-monolith:" + UUID.randomUUID(), true)
                    .withFileFromPath("Dockerfile", requiredPath("eagle.smoke.dockerfile"))
                    .withFileFromPath("app.jar", requiredPath("eagle.smoke.monolithJar"))
                    .withBuildArg("JAR_FILE", "app.jar"))
            .withNetwork(network).withNetworkAliases("monolith")
            .withExposedPorts(8080, 18080)
            .withEnv("SPRING_PROFILES_ACTIVE", "prod")
            .withEnv("JAVA_OPTS_APPEND", "-Xmx768m -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2")
            .withEnv("DB_HOST", "postgres").withEnv("DB_USERNAME", postgres.getUsername())
            .withEnv("DB_PASSWORD", password)
            .withEnv("REDIS_HOST", "redis").withEnv("REDIS_PASSWORD", password)
            .withEnv("CORS_ALLOWED_ORIGINS", ProductionServices.CORS_ORIGIN)
            .withEnv("EAGLE_TENANT_ENABLED", "true")
            .withEnv("EAGLE_ADMIN_USERNAME", ProductionServices.ADMIN_USERNAME)
            .withEnv("EAGLE_ADMIN_PASSWORD", adminPassword)
            .withEnv("EAGLE_ADMIN_PHONE", "13800138000")
            .withEnv("EAGLE_OAUTH_ISSUER", "http://monolith:8080")
            .withEnv("EAGLE_JWT_KEYSTORE_LOCATION", "file:/jwt.p12")
            .withEnv("EAGLE_JWT_KEYSTORE_PASSWORD", keyStorePassword)
            .withEnv("EAGLE_REMEMBER_ME_KEY", UUID.randomUUID().toString())
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(18080)
                    .withStartupTimeout(Duration.parse(System.getProperty("eagle.smoke.startupTimeout"))));

    @Override
    void start(Path workDir) throws IOException, InterruptedException {
        var keyStore = generateKeyStore(workDir);
        Startables.deepStart(Stream.of(postgres, redis)).join();
        app.withCopyFileToContainer(MountableFile.forHostPath(keyStore, 0644), "/jwt.p12");
        app.start();
        if (app.getLogs().contains("启动期 HTTP 拉取 admin Account 失败")) {
            throw new IllegalStateException("单体管理员启动期进程内同步失败");
        }
    }

    @Override
    URI gateway() {
        return endpoint(app, 8080);
    }

    @Override
    Connection systemDatabase() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), password);
    }

    @Override
    List<String> applicationLogs() {
        return List.of(app.getLogs());
    }

    @Override
    public void close() {
        try (network; postgres; redis; app) {
            // 先关闭应用，再释放单体独占的存储和网络。
        }
    }
}
