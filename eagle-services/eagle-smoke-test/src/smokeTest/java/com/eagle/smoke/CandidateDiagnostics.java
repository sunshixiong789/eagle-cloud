package com.eagle.smoke;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.LocalCapacityProbe.metric;

/** 仅在独占复验中输出阶段和耗时。路径按固定类别记录，不记录查询、业务标识、头部或正文。 */
final class CandidateDiagnostics {
    private static final boolean ENABLED = System.getenv("EAGLE_STABILITY_RUN") != null;
    private static final Set<String> ROUTES = Set.of("/login", "/login/sms", "/oauth2/token", "/oauth2/authorize",
            "/oauth2/jwks", "/accounts/register", "/roles", "/system/roles", "/system/api/files");
    private @org.jspecify.annotations.Nullable Thread sampler;

    static void mark(String phase) {
        if (ENABLED) {
            System.out.println("V07 " + System.currentTimeMillis() + " " + phase);
        }
    }

    static void elapsed(String phase, long start) {
        if (ENABLED) {
            mark(phase + " ms=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }

    static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        if (!ENABLED) {
            return client.send(request, handler);
        }
        String path = request.uri().getPath();
        String name = "request " + request.method() + " " + (ROUTES.contains(path) ? path : "other");
        long start = System.nanoTime();
        int status = 0;
        try {
            var response = client.send(request, handler);
            status = response.statusCode();
            return response;
        } finally {
            elapsed(name + " status=" + status, start);
        }
    }

    void start(TenantSmokeEnvironment environment) {
        if (!ENABLED || sampler != null) {
            return;
        }
        sampler = Thread.startVirtualThread(() -> {
            try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        int index = 0;
                        for (var endpoint : environment.managementEndpoints()) {
                            var request = HttpRequest.newBuilder(endpoint.resolve("/actuator/prometheus"))
                                    .timeout(Duration.ofSeconds(3)).build();
                            var result = client.send(request, HttpResponse.BodyHandlers.ofString());
                            if (result.statusCode() != 200) {
                                mark("sample_unavailable status=" + result.statusCode());
                                continue;
                            }
                            String body = result.body();
                            mark("jvm index=" + index++ + " pending=" + metric(body, "hikaricp_connections_pending")
                                    + " pool=" + metric(body, "hikaricp_connections_max")
                                    + " timeouts=" + metric(body, "hikaricp_connections_timeout_total")
                                    + " gcSeconds=" + metric(body, "jvm_gc_pause_seconds_sum"));
                        }
                    } catch (IOException | RuntimeException unavailable) {
                        mark("sample_unavailable " + unavailable.getClass().getSimpleName());
                    }
                    Thread.sleep(Duration.ofSeconds(10));
                }
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
        });
    }

    void stop() {
        if (sampler != null) {
            sampler.interrupt();
        }
    }
}
