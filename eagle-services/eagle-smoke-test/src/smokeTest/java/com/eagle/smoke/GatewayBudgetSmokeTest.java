package com.eagle.smoke;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.utility.MountableFile;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** 实测 Servlet 网关的慢依赖超时、写入次数及恢复。 */
class GatewayBudgetSmokeTest {

    @Test
    @DisplayName("慢依赖在总预算内失败，POST 不重放，恢复后重新可用")
    void shouldBoundAttemptsWhenDownstreamTimesOut() throws Exception {
        try (var network = Network.newNetwork();
             var redis = new GenericContainer<>("redis:8.6.1-alpine").withNetwork(network).withNetworkAliases("redis");
             var target = new GenericContainer<>("eclipse-temurin:25-jre-alpine")
                     .withNetwork(network).withNetworkAliases("latency").withExposedPorts(8080)
                     .withCopyFileToContainer(MountableFile.forClasspathResource("com/eagle/smoke/LatencyBackend.class"),
                             "/app/com/eagle/smoke/LatencyBackend.class")
                     .withCommand("java", "-cp", "/app", "com.eagle.smoke.LatencyBackend")
                     .waitingFor(Wait.forHttp("/"));
             var gateway = TenantSmokeEnvironment.serviceImage("gateway",
                     TenantSmokeEnvironment.requiredPath("eagle.smoke.gatewayJar"), 8080)
                     .withNetwork(network).withExposedPorts(8080, 18080)
                     .withEnv("SPRING_PROFILES_ACTIVE", "prod").withEnv("REDIS_HOST", "redis")
                     .withEnv("CONSUL_CONFIG_ENABLED", "false").withEnv("CONSUL_DISCOVERY_ENABLED", "false")
                     .withEnv("SPRING_CLOUD_CONSUL_ENABLED", "false")
                     .withEnv("SPRING_CLOUD_CONSUL_CONFIG_IMPORT_CHECK_ENABLED", "false")
                     .withEnv("JAVA_OPTS_APPEND", "-Xmx512m -XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2")
                     .withEnv("CORS_ALLOWED_ORIGINS", ProductionServices.CORS_ORIGIN)
                     .withEnv("EAGLE_GATEWAY_ROUTES_SYSTEM_URI", "http://latency:8080")
                     .withEnv("SPRING_HTTP_CLIENTS_CONNECT_TIMEOUT", "500ms")
                     .withEnv("SPRING_HTTP_CLIENTS_READ_TIMEOUT", "800ms")
                     .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(18080)
                             .withStartupTimeout(Duration.ofMinutes(3)));
             var client = HttpClient.newHttpClient()) {
            Startables.deepStart(Stream.of(redis, target)).join();
            gateway.start();
            TenantSmokeEnvironment.verifyImage("gateway", gateway);
            var entry = TenantSmokeEnvironment.endpoint(gateway, 8080);
            var backend = TenantSmokeEnvironment.endpoint(target, 8080);
            assertThat(call(client, entry, "/system/ready", "GET").statusCode()).isEqualTo(200);
            for (String method : java.util.List.of("POST", "GET")) {
                long start = System.nanoTime();
                var failed = call(client, entry, "/system/delayed", method);
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                int count = Integer.parseInt(call(client, backend, "/count/" + method, "GET").body());
                System.out.printf("P1_EVIDENCE gateway method=%s status=%d attempts=%d elapsedMs=%d%n",
                        method, failed.statusCode(), count, elapsed);
                assertThat(failed.statusCode()).isBetween(500, 599);
                assertThat(count).isBetween(1, "POST".equals(method) ? 1 : 3);
                assertThat(elapsed).isLessThan(5000);
                assertThat(call(client, entry, "/system/ready", method).statusCode()).isEqualTo(200);
            }
        }
    }

    private static HttpResponse<String> call(HttpClient client, URI base, String path, String method) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(8))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
