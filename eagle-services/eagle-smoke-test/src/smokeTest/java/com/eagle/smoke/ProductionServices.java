package com.eagle.smoke;

import org.testcontainers.consul.ConsulContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class ProductionServices implements AutoCloseable {

    static final String AUTH_ISSUER = "http://auth:9090";
    static final String CORS_ORIGIN = "https://consul-smoke.example.com";
    static final String ADMIN_USERNAME = "admin";
    private static final String USERNAME = "eagle";
    private static final int SYSTEM_PORT = 8082;
    private static final int SYSTEM_MANAGEMENT_PORT = 18082;
    private static final int AUTH_PORT = 9090;
    private static final int AUTH_MANAGEMENT_PORT = 19090;
    private static final int GATEWAY_PORT = 8080;
    private static final int GATEWAY_MANAGEMENT_PORT = 18080;
    private static final int CONSUL_PORT = 8500;
    private static final int POSTGRES_PORT = PostgreSQLContainer.POSTGRESQL_PORT;
    private static final Duration STARTUP_TIMEOUT =
            Duration.parse(System.getProperty("eagle.smoke.startupTimeout", "PT2M"));

    private final Path dockerfile = requiredPath("eagle.smoke.dockerfile");
    private final Path postgresInitScript = requiredPath("eagle.smoke.postgresInitScript");
    private final Network network = Network.newNetwork();
    private final String middlewarePassword = UUID.randomUUID().toString();
    private final String keyStorePassword = UUID.randomUUID().toString();
    private final String adminPassword = UUID.randomUUID().toString();
    private final String authToSystemSecret = UUID.randomUUID().toString();
    private final String systemToAuthSecret = UUID.randomUUID().toString();

    private final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
            .withNetwork(network)
            .withNetworkAliases("postgres")
            .withDatabaseName("eagle_system")
            .withUsername(USERNAME)
            .withPassword(middlewarePassword)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(postgresInitScript, 0644),
                    "/docker-entrypoint-initdb.d/01-init-databases.sql")
            .withStartupTimeout(Duration.ofMinutes(2));

    private final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:8.6.1-alpine"))
            .withNetwork(network)
            .withNetworkAliases("redis")
            .withCommand("redis-server", "--requirepass", middlewarePassword)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))
            .withStartupTimeout(Duration.ofMinutes(2));

    private final RabbitMQContainer rabbit = new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.2-management"))
            .withNetwork(network)
            .withNetworkAliases("rabbitmq")
            .withAdminUser(USERNAME)
            .withAdminPassword(middlewarePassword)
            .withStartupTimeout(Duration.ofMinutes(2));

    private final ConsulContainer consul = new ConsulContainer(DockerImageName.parse("hashicorp/consul:1.20"))
            .withNetwork(network)
            .withNetworkAliases("consul")
            .waitingFor(Wait.forHttp("/v1/status/leader")
                    .forPort(CONSUL_PORT)
                    .forResponsePredicate(body -> body.length() > 2))
            .withStartupTimeout(Duration.ofMinutes(2));

    private final GenericContainer<?> system = backend(
                    "system", requiredPath("eagle.smoke.systemJar"), SYSTEM_PORT, SYSTEM_MANAGEMENT_PORT)
            .withEnv("EAGLE_OAUTH_JWK_SET_URI", AUTH_ISSUER + "/oauth2/jwks");

    private final GenericContainer<?> auth = backend(
                    "auth", requiredPath("eagle.smoke.authJar"), AUTH_PORT, AUTH_MANAGEMENT_PORT)
            .withEnv("EAGLE_AUTHORIZATION_SYSTEM_ENABLED", "true")
            .withEnv("EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED", "false")
            .withEnv("EAGLE_AUTH_TO_SYSTEM_SECRET", authToSystemSecret)
            .withEnv("EAGLE_ADMIN_USERNAME", ADMIN_USERNAME)
            .withEnv("EAGLE_ADMIN_PASSWORD", adminPassword)
            .withEnv("EAGLE_JWT_KEYSTORE_LOCATION", "file:/jwt.p12")
            .withEnv("EAGLE_JWT_KEYSTORE_PASSWORD", keyStorePassword)
            .withEnv("EAGLE_REMEMBER_ME_KEY", UUID.randomUUID().toString());

    private final GenericContainer<?> gateway = service(
                    "gateway",
                    requiredPath("eagle.smoke.gatewayJar"),
                    GATEWAY_PORT,
                    GATEWAY_MANAGEMENT_PORT,
                    "-Xmx512m")
            .withEnv("REDIS_HOST", "redis")
            .withEnv("REDIS_PASSWORD", middlewarePassword);

    ProductionServices() {
        this(false);
    }

    ProductionServices(boolean multiTenancyEnabled) {
        String tenantEnabled = Boolean.toString(multiTenancyEnabled);
        system.withEnv("EAGLE_TENANT_ENABLED", tenantEnabled);
        auth.withEnv("EAGLE_TENANT_ENABLED", tenantEnabled);
        gateway.withEnv("EAGLE_TENANT_ENABLED", tenantEnabled);
    }

    void start(Path workDir) throws IOException, InterruptedException {
        Path keyStore = generateKeyStore(workDir);
        auth.withCopyFileToContainer(MountableFile.forHostPath(keyStore, 0644), "/jwt.p12");

        Startables.deepStart(Stream.of(postgres, redis, rabbit, consul)).join();
        var result = consul.execInContainer("consul", "kv", "put", "config/gateway-server,prod/data",
                "CORS_ALLOWED_ORIGINS: \"" + CORS_ORIGIN + "\"");
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("无法写入冒烟测试的 Consul 配置: " + result.getStderr());
        }

        // Auth 启动时发布管理员同步事件。System 先完成角色和消息队列初始化。
        system.start();
        auth.start();
        gateway.start();
    }

    URI auth() {
        return endpoint(auth, AUTH_PORT);
    }

    URI authManagement() {
        return endpoint(auth, AUTH_MANAGEMENT_PORT);
    }

    URI system() {
        return endpoint(system, SYSTEM_PORT);
    }

    URI systemManagement() {
        return endpoint(system, SYSTEM_MANAGEMENT_PORT);
    }

    URI gateway() {
        return endpoint(gateway, GATEWAY_PORT);
    }

    URI gatewayManagement() {
        return endpoint(gateway, GATEWAY_MANAGEMENT_PORT);
    }

    URI consul() {
        return endpoint(consul, CONSUL_PORT);
    }

    URI rabbitManagement() {
        return URI.create(rabbit.getHttpUrl());
    }

    String rabbitManagementAuthorization() {
        return "Basic " + Base64.getEncoder().encodeToString(
                (USERNAME + ":" + middlewarePassword).getBytes(StandardCharsets.UTF_8));
    }

    Connection authDatabase() throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://%s:%d/eagle_auth"
                .formatted(postgres.getHost(), postgres.getMappedPort(POSTGRES_PORT)), USERNAME, middlewarePassword);
    }

    Connection systemDatabase() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    String adminPassword() {
        return adminPassword;
    }

    String authToSystemSecret() {
        return authToSystemSecret;
    }

    String systemToAuthSecret() {
        return systemToAuthSecret;
    }

    String authLogs() {
        return auth.getLogs();
    }

    String systemLogs() {
        return system.getLogs();
    }

    String gatewayLogs() {
        return gateway.getLogs();
    }

    @Override
    public void close() {
        try (network; postgres; redis; rabbit; consul; system; auth; gateway) {
            // 按启动的相反顺序关闭服务和基础设施。
        }
    }

    private GenericContainer<?> service(
            String name, Path bootJar, int port, int managementPort, String javaOptsAppend) {
        var image = new ImageFromDockerfile("eagle-smoke-" + name, true)
                .withFileFromPath("Dockerfile", dockerfile)
                .withFileFromPath("app.jar", bootJar)
                .withBuildArg("JAR_FILE", "app.jar")
                .withBuildArg("SERVER_PORT", Integer.toString(port));
        return new GenericContainer<>(image)
                .withNetwork(network)
                .withNetworkAliases(name)
                .withEnv("SPRING_PROFILES_ACTIVE", "prod")
                .withEnv("SERVER_PORT", Integer.toString(port))
                .withEnv("MANAGEMENT_PORT", Integer.toString(managementPort))
                .withEnv("CONSUL_HOST", "consul")
                .withEnv("CONSUL_CONFIG_ENABLED", "true")
                .withEnv("CONSUL_DISCOVERY_ENABLED", "true")
                .withEnv("JAVA_OPTS_APPEND", javaOptsAppend)
                .withEnv("EAGLE_TRACING_SAMPLING_PROBABILITY", "0")
                .withExposedPorts(port, managementPort)
                .waitingFor(new WaitAllStrategy()
                        .withStrategy(Wait.forHttp("/actuator/health").forPort(managementPort))
                        .withStrategy(Wait.forHttp("/actuator/health/readiness").forPort(managementPort))
                        .withStartupTimeout(STARTUP_TIMEOUT));
    }

    private GenericContainer<?> backend(String name, Path bootJar, int port, int managementPort) {
        return service(name, bootJar, port, managementPort, "-Xmx512m")
                .withEnv(Map.ofEntries(
                        Map.entry("SPRING_DATASOURCE_URL", "jdbc:postgresql://postgres:" + POSTGRES_PORT + "/eagle_" + name),
                        Map.entry("SPRING_DATASOURCE_USERNAME", USERNAME),
                        Map.entry("SPRING_DATASOURCE_PASSWORD", middlewarePassword),
                        Map.entry("SPRING_DATA_REDIS_HOST", "redis"),
                        Map.entry("SPRING_DATA_REDIS_PASSWORD", middlewarePassword),
                        Map.entry("SPRING_RABBITMQ_HOST", "rabbitmq"),
                        Map.entry("SPRING_RABBITMQ_USERNAME", USERNAME),
                        Map.entry("SPRING_RABBITMQ_PASSWORD", middlewarePassword),
                        Map.entry("RABBITMQ_EXCHANGE_PREFIX", "prod_"),
                        Map.entry("EAGLE_SYSTEM_TO_AUTH_SECRET", systemToAuthSecret),
                        Map.entry("EAGLE_OAUTH_ISSUER", AUTH_ISSUER),
                        Map.entry("EAGLE_OAUTH_TOKEN_URI", AUTH_ISSUER + "/oauth2/token")));
    }

    private Path generateKeyStore(Path workDir) throws IOException, InterruptedException {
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

    private static Path requiredPath(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("缺少冒烟测试系统属性: " + property);
        }
        return Path.of(value);
    }

    private static URI endpoint(GenericContainer<?> container, int port) {
        return URI.create("http://" + container.getHost() + ":" + container.getMappedPort(port));
    }
}
