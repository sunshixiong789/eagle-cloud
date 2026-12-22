package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.ImageFromDockerfile;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 两种部署共用的租户验收入口和隔离测试凭据。 */
abstract class TenantSmokeEnvironment implements AutoCloseable {

    final CandidateDiagnostics diagnostics = new CandidateDiagnostics();
    final String keyStorePassword = UUID.randomUUID().toString();
    final String adminPassword = UUID.randomUUID().toString();

    static GenericContainer<?> serviceImage(String name, Path bootJar, int port) {
        if (System.getenv("EAGLE_CANDIDATE_SHA") != null) {
            String ref = System.getenv("EAGLE_IMAGE_" + name.toUpperCase(Locale.ROOT));
            if (ref == null || !ref.matches(".+@sha256:[0-9a-f]{64}")) {
                throw new IllegalStateException("缺少候选镜像摘要 " + name);
            }
            return new GenericContainer<>(ref);
        }
        var built = new ImageFromDockerfile("eagle-smoke-" + name + ":" + UUID.randomUUID(), true)
                .withFileFromPath("Dockerfile", requiredPath("eagle.smoke.dockerfile"))
                .withFileFromPath("app.jar", bootJar)
                .withBuildArg("JAR_FILE", "app.jar")
                .withBuildArg("SERVER_PORT", Integer.toString(port));
        return new GenericContainer<>(built);
    }

    /** 首副本就绪后立即采样。只记录时间和内存数字，不持久化容器日志或环境变量。 */
    static void startPrimary(String name, GenericContainer<?> container) throws IOException, InterruptedException {
        String run = System.getenv("EAGLE_P3_RUN");
        long before = System.nanoTime();
        CandidateDiagnostics.mark("starting " + name);
        container.start();
        CandidateDiagnostics.elapsed("ready " + name, before);
        if (run == null) {
            return;
        }
        Instant ready = Instant.now();
        var state = java.util.Objects.requireNonNull(container.getCurrentContainerInfo().getState());
        long readyMs = Duration.between(Instant.parse(state.getStartedAt()), ready).toMillis();
        // 计时排除镜像构建和拉取。引擎时钟与本机明显不一致时拒收样本。
        if (!run.matches("[0-9a-f]{32}") || readyMs < 1
                || readyMs > TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) + 1000) {
            throw new IllegalStateException("采样批号或容器启动时间无效");
        }
        var status = container.execInContainer("cat", "/proc/1/status");
        String body = status.getStdout();
        if (status.getExitCode() != 0 || !body.startsWith("Name:\tjava\n")) {
            throw new IllegalStateException("无法采集 Java 主进程内存");
        }
        long rss = memoryKiB(body, "VmRSS");
        long peak = memoryKiB(body, "VmHWM");
        if (rss < 1 || peak < rss) {
            throw new IllegalStateException("容器内存采样无效");
        }
        System.out.printf(Locale.ROOT, "P3_STARTUP %s %s %d %d %d%n", run, name, readyMs, rss, peak);
    }

    private static long memoryKiB(String status, String key) {
        var field = java.util.regex.Pattern.compile("(?m)^" + key + ":\\s+(\\d+) kB$").matcher(status);
        if (!field.find()) {
            throw new IllegalStateException("缺少内存指标 " + key);
        }
        return Long.parseLong(field.group(1));
    }

    static void verifyImage(String name, GenericContainer<?> container) {
        String sha = System.getenv("EAGLE_CANDIDATE_SHA");
        if (sha == null) {
            return;
        }
        String key = name.toUpperCase(Locale.ROOT);
        String id = container.getCurrentContainerInfo().getImageId();
        String ref = System.getenv("EAGLE_IMAGE_" + key);
        if (!id.equals(System.getenv("EAGLE_ID_" + key))) {
            throw new IllegalStateException("运行镜像与候选清单不符 " + name);
        }
        System.out.printf("EAGLE_CANDIDATE %s %s %s %s %s %s%n", sha, name, ref, id,
                System.getenv("EAGLE_CANDIDATE_RUN"), System.getProperty("eagle.smoke.task"));
    }

    abstract void start(Path workDir) throws IOException, InterruptedException;

    abstract void restoreDatabase() throws Exception;

    abstract URI gateway();

    abstract void checkPreviousVersion(String token) throws Exception;

    static void verifyRollback(String name, GenericContainer<?> container) {
        String run = System.getenv("EAGLE_CANDIDATE_RUN");
        if (run == null) {
            return;
        }
        String key = name.toUpperCase(Locale.ROOT);
        String id = container.getCurrentContainerInfo().getImageId();
        if (!id.equals(System.getenv("EAGLE_PREVIOUS_ID_" + key))) {
            throw new IllegalStateException("回退镜像与上版清单不符 " + name);
        }
        System.out.printf("EAGLE_ROLLBACK %s %s %s %s %s%n", run, System.getProperty("eagle.smoke.task"),
                name, System.getenv("EAGLE_PREVIOUS_" + key), id);
    }

    static GenericContainer<?> previous(String name) {
        String ref = System.getenv("EAGLE_PREVIOUS_" + name.toUpperCase(Locale.ROOT));
        if (ref == null || !ref.matches(".+@sha256:[0-9a-f]{64}")) {
            throw new IllegalStateException("未指定上版镜像摘要 " + name);
        }
        return new GenericContainer<>(ref);
    }

    abstract List<URI> managementEndpoints();

    abstract GenericContainer<?> cache();

    abstract String cachePassword();

    static boolean reliability() {
        return "true".equals(System.getenv("EAGLE_RELIABILITY"));
    }

    abstract List<String> applicationLogs();

    Connection authDatabase() throws SQLException {
        return systemDatabase();
    }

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
