package com.eagle.smoke;

import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import org.testcontainers.consul.ConsulContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

final class ProductionServices extends TenantSmokeEnvironment {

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
            Duration.parse(System.getProperty("eagle.smoke.startupTimeout"));

    private final Path postgresInitScript = requiredPath("eagle.smoke.postgresInitScript");
    private final Network network = Network.newNetwork();
    private final String middlewarePassword = UUID.randomUUID().toString();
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
            .withCommand("redis-server", "--appendonly", "yes", "--appendfsync", "always",
                    "--maxmemory-policy", "noeviction", "--requirepass", middlewarePassword)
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

    private final GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("eagle.smoke.minioImage")))
            .withNetwork(network).withNetworkAliases("minio")
            .withEnv("MINIO_ROOT_USER", USERNAME)
            .withEnv("MINIO_ROOT_PASSWORD", middlewarePassword)
            .withCommand("server", "/data")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    private final GenericContainer<?> sms = new GenericContainer<>("eclipse-temurin:25-jre-alpine")
            .withNetwork(network).withNetworkAliases("sms")
            .withCopyFileToContainer(MountableFile.forClasspathResource("com/eagle/smoke/SmsWebhook.class"),
                    "/app/com/eagle/smoke/SmsWebhook.class")
            .withCommand("java", "-cp", "/app", "com.eagle.smoke.SmsWebhook")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/"));

    private final GenericContainer<?> system = backend(
                    "system", requiredPath("eagle.smoke.systemJar"), SYSTEM_PORT, SYSTEM_MANAGEMENT_PORT)
            .withEnv("EAGLE_FILE_BUCKET", "smoke-files")
            .withEnv("EAGLE_FILE_TENANT_QUOTA_MB", "18")
            .withEnv("EAGLE_WEBSOCKET_TENANTSESSIONLIMIT", "2")
            .withEnv("EAGLE_STORAGE_MINIO_ENDPOINT", "http://minio:9000")
            .withEnv("EAGLE_STORAGE_MINIO_ACCESS_KEY", USERNAME)
            .withEnv("EAGLE_STORAGE_MINIO_SECRET_KEY", middlewarePassword)
            .withEnv("EAGLE_OAUTH_JWK_SET_URI", AUTH_ISSUER + "/oauth2/jwks");

    private final GenericContainer<?> auth = backend(
                    "auth", requiredPath("eagle.smoke.authJar"), AUTH_PORT, AUTH_MANAGEMENT_PORT)
            .withEnv("EAGLE_AUTHORIZATION_SYSTEM_ENABLED", "true")
            .withEnv("EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED", "false")
            .withEnv("EAGLE_AUTH_TO_SYSTEM_SECRET", authToSystemSecret)
            .withEnv("EAGLE_ADMIN_USERNAME", ADMIN_USERNAME)
            .withEnv("EAGLE_ADMIN_PASSWORD", adminPassword)
            .withEnv("EAGLE_ADMIN_PHONE", "13800138000")
            .withEnv("SMS_WEBHOOK_URL", "http://sms:8080/")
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

    private final GenericContainer<?> authPeer = peer(auth, "auth-b", AUTH_PORT, AUTH_MANAGEMENT_PORT);
    private final GenericContainer<?> systemPeer = peer(system, "system-b", SYSTEM_PORT, SYSTEM_MANAGEMENT_PORT);
    private final GenericContainer<?> gatewayPeer = peer(gateway, "gateway-b", GATEWAY_PORT, GATEWAY_MANAGEMENT_PORT);

    ProductionServices() {
        this(false);
    }

    ProductionServices(boolean multiTenancyEnabled) {
        String tenantEnabled = Boolean.toString(multiTenancyEnabled);
        if (!multiTenancyEnabled || reliability()) {
            system.withEnv("EAGLE_FILE_RECOVERY_DELAY", "PT2S");
            systemPeer.withEnv("EAGLE_FILE_RECOVERY_DELAY", "PT2S");
        }
        Stream.of(system, auth, gateway, systemPeer, authPeer, gatewayPeer)
                .forEach(container -> container.withEnv("EAGLE_TENANT_ENABLED", tenantEnabled));
    }

    private final GenericContainer<?> authEntry = new GenericContainer<>("eclipse-temurin:25-jre-alpine")
            .withNetwork(network).withNetworkAliases("drill-auth")
            .withCopyFileToContainer(MountableFile.forClasspathResource("com/eagle/smoke/DrillAuthEntry.class"),
                    "/app/com/eagle/smoke/DrillAuthEntry.class")
            .withCommand("java", "-Xmx64m", "-Dsun.net.inetaddr.ttl=1", "-cp", "/app", "com.eagle.smoke.DrillAuthEntry")
            .waitingFor(Wait.forLogMessage(".*internal entry ready.*\\n", 1));

    void startInternalEntry() {
        authEntry.start();
        String base = "http://drill-auth:9090/oauth2/";
        Stream.of(system, systemPeer).forEach(node -> node.withEnv("EAGLE_OAUTH_JWK_SET_URI", base + "jwks"));
        Stream.of(system, systemPeer, auth, authPeer).forEach(node -> node.withEnv("EAGLE_OAUTH_TOKEN_URI", base + "token"));
    }

    long jwksReads(boolean second) {
        String marker = second ? "served auth-b GET 200" : "served auth GET 200";
        return authEntry.getLogs().lines().filter(marker::equals).count();
    }

    void start(Path workDir) throws IOException, InterruptedException {
        startInfrastructure(workDir);
        startApplications();
    }

    void startInfrastructure(Path workDir) throws IOException, InterruptedException {
        Path keyStore = generateKeyStore(workDir);
        signingKey = MountableFile.forHostPath(keyStore, 0644);
        auth.withCopyFileToContainer(java.util.Objects.requireNonNull(signingKey), "/jwt.p12");

        authPeer.withCopyFileToContainer(MountableFile.forHostPath(keyStore, 0644), "/jwt.p12");
        Startables.deepStart(Stream.of(postgres, redis, rabbit, consul, minio, sms)).join();
        try (var client = MinioClient.builder().endpoint(endpoint(minio, 9000).toString())
                .credentials(USERNAME, middlewarePassword).build()) {
            client.makeBucket(MakeBucketArgs.builder().bucket("smoke-files").build());
        } catch (InterruptedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("无法初始化测试用的共享对象桶", ex);
        }
        var result = consul.execInContainer("consul", "kv", "put", "config/gateway-server,prod/data",
                "CORS_ALLOWED_ORIGINS: \"" + CORS_ORIGIN + "\"");
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("无法写入冒烟测试的 Consul 配置: " + result.getStderr());
        }
    }

    @Override
    void restoreDatabase() throws Exception {
        if (gatewayPeer.isRunning() || authPeer.isRunning() || systemPeer.isRunning()) {
            throw new IllegalStateException("恢复前必须停止全部副本");
        }
        gateway.stop();
        auth.stop();
        system.stop();
        RecoveryDatabase.restore(postgres, List.of("auth", "system"));
        startApplications();
    }

    void startApplications() throws IOException, InterruptedException {
        // Auth 启动时发布管理员同步事件。System 先完成角色和消息队列初始化。
        startPrimary("system", system);
        startPrimary("auth", auth);
        startPrimary("gateway", gateway);
        verifyImage("system", system);
        verifyImage("auth", auth);
        verifyImage("gateway", gateway);
        diagnostics.start(this);
    }

    // 只操作本测试独占的 Redis，保留已写入的在线记录，同时让新增写入明确失败。
    void setRedisWriteLimit(boolean limited) throws IOException, InterruptedException {
        var result = redis.execInContainer("redis-cli", "--no-auth-warning", "-a", middlewarePassword,
                "CONFIG", "SET", "maxmemory", limited ? "1" : "0");
        if (result.getExitCode() != 0 || !"OK".equals(result.getStdout().trim())) {
            throw new IllegalStateException("设置测试 Redis 内存上限失败");
        }
    }

    void restartSystem() {
        system.stop();
        system.start();
        verifyImage("system", system);
    }

    URI restartSystemPeer() {
        systemPeer.stop();
        systemPeer.start();
        verifyImage("system", systemPeer);
        return systemPeer();
    }

    void startPeers() {
        Startables.deepStart(Stream.of(authPeer, systemPeer, gatewayPeer)).join();
        verifyImage("system", systemPeer);
        verifyImage("auth", authPeer);
        verifyImage("gateway", gatewayPeer);
    }

    void stopPeers() {
        Stream.of(gatewayPeer, authPeer, systemPeer).parallel().forEach(GenericContainer::stop);
    }

    private @org.jspecify.annotations.Nullable MountableFile signingKey;

    @Override
    List<URI> managementEndpoints() {
        if (!authPeer.isRunning()) {
            return List.of(authManagement(), systemManagement(), gatewayManagement());
        }
        return List.of(authManagement(), systemManagement(), gatewayManagement(),
                endpoint(authPeer, AUTH_MANAGEMENT_PORT), endpoint(systemPeer, SYSTEM_MANAGEMENT_PORT),
                endpoint(gatewayPeer, GATEWAY_MANAGEMENT_PORT));
    }

    GenericContainer<?> objectStore() {
        return minio;
    }

    List<GenericContainer<?>> applicationGroup(boolean second) {
        return second ? List.of(gatewayPeer, systemPeer, authPeer) : List.of(gateway, system, auth);
    }

    @Override
    GenericContainer<?> cache() {
        return redis;
    }

    @Override
    String cachePassword() {
        return middlewarePassword;
    }

    @Override
    void checkPreviousVersion(String token) throws Exception {
        try (var oldSystem = previous("system").withNetwork(network).withNetworkAliases("rollback-system")
                .withEnv(system.getEnvMap()).withExposedPorts(SYSTEM_PORT, SYSTEM_MANAGEMENT_PORT)
                .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(SYSTEM_MANAGEMENT_PORT)
                        .withStartupTimeout(STARTUP_TIMEOUT));
             var oldAuth = previous("auth").withNetwork(network).withNetworkAliases("rollback-auth")
                     .withEnv(auth.getEnvMap()).withCopyFileToContainer(java.util.Objects.requireNonNull(signingKey), "/jwt.p12")
                     .withExposedPorts(AUTH_PORT, AUTH_MANAGEMENT_PORT)
                     .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(AUTH_MANAGEMENT_PORT)
                             .withStartupTimeout(STARTUP_TIMEOUT))) {
            Startables.deepStart(Stream.of(oldSystem, oldAuth)).join();
            verifyRollback("auth", oldAuth);
            verifyRollback("system", oldSystem);
            ReliabilityProbe.previousWrite(endpoint(oldSystem, SYSTEM_PORT), token, false);
            try (var client = java.net.http.HttpClient.newHttpClient()) {
                var jwks = java.net.http.HttpRequest.newBuilder(endpoint(oldAuth, AUTH_PORT).resolve("/oauth2/jwks"))
                        .timeout(Duration.ofSeconds(10)).build();
                if (client.send(jwks, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode() != 200) {
                    throw new IllegalStateException("回退 Auth 的签名公钥不可用");
                }
            }
        }
    }

    URI authPeer() {
        return endpoint(authPeer, AUTH_PORT);
    }

    URI systemPeer() {
        return endpoint(systemPeer, SYSTEM_PORT);
    }

    URI gatewayPeer() {
        return endpoint(gatewayPeer, GATEWAY_PORT);
    }

    URI sms() {
        return endpoint(sms, 8080);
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

    @Override
    Connection authDatabase() throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://%s:%d/eagle_auth"
                .formatted(postgres.getHost(), postgres.getMappedPort(POSTGRES_PORT)), USERNAME, middlewarePassword);
    }

    Connection systemDatabase() throws SQLException {
        long start = System.nanoTime();
        try {
            return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        } finally {
            CandidateDiagnostics.elapsed("observer system", start);
        }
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
    List<String> applicationLogs() {
        return Stream.of(auth, authPeer, system, systemPeer, gateway, gatewayPeer)
                .map(GenericContainer::getLogs).toList();
    }

    @Override
    public void close() {
        diagnostics.stop();
        try (network; postgres; redis; rabbit; consul; minio; sms; authEntry; system; auth; gateway; systemPeer; authPeer; gatewayPeer) {
            // 按启动的相反顺序关闭服务和基础设施。
        }
    }

    private GenericContainer<?> peer(GenericContainer<?> source, String alias, int port, int managementPort) {
        return new GenericContainer<>(source.getImage())
                .withNetwork(network).withNetworkAliases(alias)
                .withEnv(source.getEnvMap())
                .withExposedPorts(port, managementPort)
                .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(managementPort)
                        .withStartupTimeout(STARTUP_TIMEOUT));
    }

    private GenericContainer<?> service(
            String name, Path bootJar, int port, int managementPort, String javaOptsAppend) {
        return serviceImage(name, bootJar, port)
                .withNetwork(network)
                .withNetworkAliases(name)
                .withEnv("SPRING_PROFILES_ACTIVE", "prod")
                .withEnv("SERVER_PORT", Integer.toString(port))
                .withEnv("MANAGEMENT_PORT", Integer.toString(managementPort))
                .withEnv("CONSUL_HOST", "consul")
                .withEnv("CONSUL_CONFIG_ENABLED", "true")
                .withEnv("CONSUL_DISCOVERY_ENABLED", "true")
                .withEnv("SPRING_CONFIG_IMPORT", "consul:")
                // 六个测试 JVM 共享同一 Docker 主机，避免按主机内存比例把每个初始堆设到上限。
                .withEnv("JAVA_OPTS_APPEND", javaOptsAppend + " -Xms96m -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2")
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
}
