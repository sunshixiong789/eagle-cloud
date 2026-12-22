package com.eagle.smoke;

import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Volume;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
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
            .withCommand("redis-server", "--appendonly", "yes", "--appendfsync", "always",
                    "--maxmemory-policy", "noeviction", "--requirepass", password)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1));
    private final boolean clustered = Boolean.getBoolean("eagle.smoke.monolithHa");
    private final String volume = "eagle-smoke-files-" + UUID.randomUUID();
    private final GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse(
            System.getProperty("eagle.smoke.minioImage")))
            .withNetwork(network).withNetworkAliases("minio")
            .withEnv("MINIO_ROOT_USER", "eagle").withEnv("MINIO_ROOT_PASSWORD", password)
            .withCommand("server", "/data").withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    private final GenericContainer<?> app = serviceImage("monolith", requiredPath("eagle.smoke.monolithJar"), 8080)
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

    private final GenericContainer<?> peer = new GenericContainer<>(app.getImage())
            .withNetwork(network).withNetworkAliases("monolith-b")
            .withExposedPorts(8080, 18080)
            .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(18080)
                    .withStartupTimeout(Duration.parse(System.getProperty("eagle.smoke.startupTimeout"))));

    @Override
    void start(Path workDir) throws IOException, InterruptedException {
        var keyStore = generateKeyStore(workDir);
        Startables.deepStart(Stream.of(postgres, redis)).join();
        signingKey = MountableFile.forHostPath(keyStore, 0644);
        app.withEnv("EAGLE_DEPLOYMENT_SPEC", clustered ? "ha" : "lite")
                .withEnv("EAGLE_DEPLOYMENT_POOL", "20")
                .withEnv("EAGLE_DEPLOYMENT_ALLOCATED", clustered ? "40" : "20")
                .withEnv("EAGLE_DEPLOYMENT_SURGE", "0")
                .withEnv("DB_POOL_MAX", "20")
                .withEnv("EAGLE_FILE_TENANT_QUOTA_MB", "18")
                .withEnv("EAGLE_WEBSOCKET_TENANTSESSIONLIMIT", "2");
        app.withCopyFileToContainer(java.util.Objects.requireNonNull(signingKey), "/jwt.p12");
        if (reliability()) {
            app.withEnv("EAGLE_FILE_RECOVERY_DELAY", "PT2S");
        }
        if (clustered) {
            minio.start();
            try (var client = MinioClient.builder().endpoint(endpoint(minio, 9000).toString())
                    .credentials("eagle", password).build()) {
                client.makeBucket(MakeBucketArgs.builder().bucket("shared-files").build());
            } catch (InterruptedException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IOException("初始化单体共享存储失败", ex);
            }
            app.withEnv("EAGLE_DEPLOYMENT_REPLICAS", "2").withEnv("EAGLE_STORAGE_TYPE", "minio")
                    .withEnv("EAGLE_FILE_BUCKET", "shared-files")
                    .withEnv("EAGLE_STORAGE_MINIO_ENDPOINT", "http://minio:9000")
                    .withEnv("EAGLE_STORAGE_MINIO_ACCESS_KEY", "eagle")
                    .withEnv("EAGLE_STORAGE_MINIO_SECRET_KEY", password);
            peer.withEnv(app.getEnvMap()).withCopyFileToContainer(MountableFile.forHostPath(keyStore, 0644), "/jwt.p12");
        } else {
            app.withEnv("EAGLE_DEPLOYMENT_REPLICAS", "1").withEnv("EAGLE_STORAGE_TYPE", "local")
                    .withEnv("EAGLE_STORAGE_BASE_PATH", "/data/eagle/storage");
            postgres.getDockerClient().createVolumeCmd().withName(volume).exec();
            app.withCreateContainerCmdModifier(command -> java.util.Objects.requireNonNull(command.getHostConfig())
                    .withBinds(new Bind(volume, new Volume("/data/eagle/storage"))));
        }
        startPrimary("monolith", app);
        verifyImage("monolith", app);
        if (app.getLogs().contains("启动期 HTTP 拉取 admin Account 失败")) {
            throw new IllegalStateException("单体管理员启动期进程内同步失败");
        }
    }

    private @org.jspecify.annotations.Nullable MountableFile signingKey;

    @Override
    List<URI> managementEndpoints() {
        return peer.isRunning() ? List.of(endpoint(app, 18080), endpoint(peer, 18080))
                : List.of(endpoint(app, 18080));
    }

    GenericContainer<?> objectStore() {
        return minio;
    }

    List<GenericContainer<?>> applicationGroup(boolean second) {
        return List.of(second ? peer : app);
    }

    @Override
    GenericContainer<?> cache() {
        return redis;
    }

    @Override
    String cachePassword() {
        return password;
    }

    @Override
    void checkPreviousVersion(String token) throws Exception {
        try (var old = previous("monolith").withNetwork(network).withNetworkAliases("rollback")
                .withEnv(app.getEnvMap()).withCopyFileToContainer(java.util.Objects.requireNonNull(signingKey), "/jwt.p12")
                .withExposedPorts(8080, 18080)
                .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(18080)
                        .withStartupTimeout(Duration.ofMinutes(5)))) {
            if (!clustered) {
                app.stop();
                old.withCreateContainerCmdModifier(cmd -> java.util.Objects.requireNonNull(cmd.getHostConfig())
                        .withBinds(new Bind(volume, new Volume("/data/eagle/storage"))));
            }
            String previousToken = null;
            long previousDeadline = 0;
            try {
                old.start();
                verifyRollback("monolith", old);
                ReliabilityProbe.previousWrite(endpoint(old, 8080), token, true);
                if (!clustered) {
                    previousToken = MultiTenancySmokeTest.loginPkce(endpoint(old, 8080),
                            ProductionServices.ADMIN_USERNAME, adminPassword());
                    previousDeadline = PreviousSessionProbe.deadline(this, previousToken);
                }
            } finally {
                old.stop();
                if (!clustered) {
                    if (old.isRunning()) {
                        throw new IllegalStateException("旧写入端仍在运行");
                    }
                    PreviousSessionProbe.invalidate(this);
                    app.start();
                    verifyImage("monolith", app);
                }
            }
            if (previousToken != null) {
                PreviousSessionProbe.verify(this, previousToken, token, previousDeadline);
            }
        }
    }

    void restoreDatabase() throws Exception {
        if (clustered || peer.isRunning()) {
            throw new IllegalStateException("恢复演练仅限临时 Lite 实例");
        }
        app.stop();
        RecoveryAcceptanceProbe.stageUploads();
        var result = postgres.execInContainer("sh", "-ec", """
                pg_dump -U eagle -Fc -f /tmp/snapshot eagle_monolith
                createdb -U eagle restored
                pg_restore -U eagle --exit-on-error -d restored /tmp/snapshot
                psql -U eagle -d postgres -v ON_ERROR_STOP=1 -c 'alter database eagle_monolith rename to original'
                psql -U eagle -d postgres -v ON_ERROR_STOP=1 -c 'alter database restored rename to eagle_monolith'
                """);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("临时数据库恢复失败 " + result.getStderr());
        }
        app.start();
        verifyImage("monolith", app);
    }

    boolean clustered() {
        return clustered;
    }

    URI startPeer() {
        peer.start();
        verifyImage("monolith", peer);
        return endpoint(peer, 8080);
    }

    void stopWriter() {
        if (clustered) {
            peer.stop();
        } else {
            app.stop();
            app.start();
            verifyImage("monolith", app);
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
        return peer.isRunning() ? List.of(app.getLogs(), peer.getLogs()) : List.of(app.getLogs());
    }

    @Override
    public void close() {
        try (network; postgres; redis; minio; app; peer) {
            // 先关闭应用，再释放单体独占的存储和网络。
        } finally {
            if (!clustered && postgres.getDockerClient().listVolumesCmd().exec().getVolumes().stream()
                    .anyMatch(item -> volume.equals(item.getName()))) {
                postgres.getDockerClient().removeVolumeCmd(volume).exec();
            }
        }
    }
}
