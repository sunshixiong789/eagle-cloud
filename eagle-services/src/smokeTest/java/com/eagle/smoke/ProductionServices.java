package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.startupcheck.IsRunningStartupCheckStrategy;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class ProductionServices implements AutoCloseable {

    static final String AUTH_ISSUER = "http://auth:9090";
    static final String CORS_ORIGIN = "https://consul-smoke.example.com";
    static final String ADMIN_USERNAME = "admin";
    private static final String USERNAME = "eagle";
    private static final String JAVA_IMAGE = "eclipse-temurin:25-jre-alpine";
    private static final int SYSTEM_PORT = 8082;
    private static final int AUTH_PORT = 9090;
    private static final int GATEWAY_PORT = 8080;
    private static final int CONSUL_PORT = 8500;

    private final Path servicesDir = Path.of(System.getProperty("eagle.smoke.servicesDir"));
    private final Network network = Network.newNetwork();
    private final String middlewarePassword = UUID.randomUUID().toString();
    private final String keyStorePassword = UUID.randomUUID().toString();
    private final String adminPassword = UUID.randomUUID().toString();
    private final String authToSystemSecret = UUID.randomUUID().toString();
    private final String systemToAuthSecret = UUID.randomUUID().toString();

    private final GenericContainer<?> postgres = container("postgres:16-alpine", "postgres")
            .withEnv("POSTGRES_USER", USERNAME)
            .withEnv("POSTGRES_PASSWORD", middlewarePassword)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(servicesDir.resolve("postgres-init/init-databases-dev.sql")),
                    "/docker-entrypoint-initdb.d/01-eagle-databases.sql")
            // PostgreSQL 会为初始化脚本先启动一次临时实例。
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));

    private final GenericContainer<?> redis = container("redis:8.6.1-alpine", "redis")
            .withCommand("redis-server", "--requirepass", middlewarePassword)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));

    private final GenericContainer<?> rabbit = container("rabbitmq:4.2-management", "rabbitmq")
            .withEnv("RABBITMQ_DEFAULT_USER", USERNAME)
            .withEnv("RABBITMQ_DEFAULT_PASS", middlewarePassword)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));

    private final GenericContainer<?> consul = container("hashicorp/consul:1.20", "consul")
            .withCommand("agent", "-dev", "-client=0.0.0.0")
            .withExposedPorts(CONSUL_PORT)
            .waitingFor(Wait.forHttp("/v1/status/leader").forResponsePredicate(body -> body.length() > 2));

    private final GenericContainer<?> system = backend("system", SYSTEM_PORT)
            .withEnv("SPRING_CLOUD_DISCOVERY_CLIENT_SIMPLE_INSTANCES_AUTH_0_URI", AUTH_ISSUER)
            .withEnv("EAGLE_OAUTH_JWK_SET_URI", AUTH_ISSUER + "/oauth2/jwks");

    private final GenericContainer<?> auth = backend("auth", AUTH_PORT)
            .withEnv("SPRING_CLOUD_DISCOVERY_CLIENT_SIMPLE_INSTANCES_SYSTEM_0_URI", "http://system:" + SYSTEM_PORT)
            .withEnv("EAGLE_AUTHORIZATION_SYSTEM_ENABLED", "true")
            .withEnv("EAGLE_AUTH_TO_SYSTEM_SECRET", authToSystemSecret)
            .withEnv("EAGLE_ADMIN_USERNAME", ADMIN_USERNAME)
            .withEnv("EAGLE_ADMIN_PASSWORD", adminPassword)
            .withEnv("EAGLE_JWT_KEYSTORE_LOCATION", "file:/jwt.p12")
            .withEnv("EAGLE_JWT_KEYSTORE_PASSWORD", keyStorePassword)
            .withEnv("EAGLE_REMEMBER_ME_KEY", UUID.randomUUID().toString());

    private final GenericContainer<?> gateway = service("gateway", GATEWAY_PORT)
            .withEnv("REDIS_HOST", "redis")
            .withEnv("REDIS_PASSWORD", middlewarePassword)
            .withEnv("CONSUL_HOST", "consul")
            .withEnv("CONSUL_CONFIG_ENABLED", "true")
            .withEnv("CONSUL_DISCOVERY_ENABLED", "true");

    void start(Path workDir) throws IOException, InterruptedException {
        Path keyStore = generateKeyStore(workDir);
        auth.withCopyFileToContainer(MountableFile.forHostPath(keyStore), "/jwt.p12");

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

    URI system() {
        return endpoint(system, SYSTEM_PORT);
    }

    URI gateway() {
        return endpoint(gateway, GATEWAY_PORT);
    }

    URI consul() {
        return endpoint(consul, CONSUL_PORT);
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

    private GenericContainer<?> container(String image, String alias) {
        return new GenericContainer<>(DockerImageName.parse(image))
                .withNetwork(network)
                .withNetworkAliases(alias)
                .withStartupCheckStrategy(new IsRunningStartupCheckStrategy())
                .withStartupTimeout(Duration.ofMinutes(2));
    }

    private GenericContainer<?> service(String name, int port) {
        Path jar = servicesDir.resolve("eagle-" + name + "-service/build/docker/application.jar");
        return container(JAVA_IMAGE, name)
                .withCopyFileToContainer(MountableFile.forHostPath(jar), "/application.jar")
                .withCommand("java", "-Xmx512m", "-jar", "/application.jar")
                .withEnv("SPRING_PROFILES_ACTIVE", "prod")
                .withEnv("SERVER_PORT", Integer.toString(port))
                .withEnv("EAGLE_TRACING_SAMPLING_PROBABILITY", "0")
                .withExposedPorts(port)
                .waitingFor(new WaitAllStrategy()
                        .withStrategy(Wait.forHttp("/actuator/health"))
                        .withStrategy(Wait.forHttp("/actuator/health/readiness"))
                        .withStartupTimeout(Duration.ofMinutes(2)));
    }

    private GenericContainer<?> backend(String name, int port) {
        return service(name, port)
                .withEnv(Map.ofEntries(
                        Map.entry("SPRING_CLOUD_CONSUL_ENABLED", "false"),
                        Map.entry("SPRING_CLOUD_CONSUL_CONFIG_ENABLED", "false"),
                        Map.entry("SPRING_DATASOURCE_URL", "jdbc:postgresql://postgres:5432/eagle_" + name),
                        Map.entry("SPRING_DATASOURCE_USERNAME", USERNAME),
                        Map.entry("SPRING_DATASOURCE_PASSWORD", middlewarePassword),
                        Map.entry("SPRING_DATA_REDIS_HOST", "redis"),
                        Map.entry("SPRING_DATA_REDIS_PASSWORD", middlewarePassword),
                        Map.entry("SPRING_RABBITMQ_HOST", "rabbitmq"),
                        Map.entry("SPRING_RABBITMQ_USERNAME", USERNAME),
                        Map.entry("SPRING_RABBITMQ_PASSWORD", middlewarePassword),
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

    private static URI endpoint(GenericContainer<?> container, int port) {
        return URI.create("http://" + container.getHost() + ":" + container.getMappedPort(port));
    }
}
