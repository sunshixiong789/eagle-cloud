package com.eagle.smoke;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static com.eagle.smoke.LocalCapacityProbe.metric;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 在隔离环境中对 Redis 读写施加短暂停顿，并单独拒绝集合查询。 */
final class BlacklistBudgetProbe {
    static String redis(String... args) throws Exception {
        var command = new ArrayList<>(List.of("redis-cli", "--no-auth-warning", "-a", SERVICES.cachePassword()));
        command.addAll(List.of(args));
        var result = SERVICES.cache().execInContainer(command.toArray(String[]::new));
        assertThat(result.getExitCode()).isZero();
        return result.getStdout().strip();
    }

    static void verify(String token) throws Exception {
        String email = "budget@example.invalid";
        send(HTTP, postJson(authorized(SERVICES.gateway(), "/auth/admin/blacklist", token),
                Map.of("type", "EMAIL", "value", email, "reason", "budget")), 201);
        await().atMost(Duration.ofSeconds(12)).until(() -> "1".equals(redis("SISMEMBER", "auth:blacklist:EMAIL", email)));
        for (String phase : List.of("ALL", "WRITE", "DENY", "RESTORED")) {
            redis("SREM", "auth:blacklist:EMAIL", email);
            if ("DENY".equals(phase)) {
                assertThat(redis("ACL", "SETUSER", "default", "-sismember")).isEqualTo("OK");
            }
            try {
                measure(token, phase, email);
            } finally {
                if ("DENY".equals(phase)) {
                    assertThat(redis("ACL", "SETUSER", "default", "+sismember")).isEqualTo("OK");
                }
            }
            if (!"DENY".equals(phase)) {
                await().atMost(Duration.ofSeconds(12)).until(() ->
                        "1".equals(redis("SISMEMBER", "auth:blacklist:EMAIL", email)));
            }
        }
    }

    private static void measure(String token, String phase, String email) throws Exception {
        var reads = new ArrayList<Long>();
        var writes = new ArrayList<Long>();
        var running = new AtomicBoolean(true);
        var active = new AtomicInteger();
        var waiting = new AtomicInteger();
        var repairing = new AtomicInteger();
        var failures = new AtomicInteger();
        var gate = SERVICES.gateway();
        var endpoint = SERVICES.managementEndpoints().getFirst().resolve("/actuator/prometheus");
        int initial = (int) metric(send(HTTP, HttpRequest.newBuilder(endpoint), 200).body(),
                "eagle_blacklist_repair_failures_total");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var observer = pool.submit(() -> {
                do {
                    var metrics = send(HTTP, HttpRequest.newBuilder(endpoint), 200).body();
                    active.accumulateAndGet((int) metric(metrics, "hikaricp_connections_active"), Math::max);
                    waiting.accumulateAndGet((int) metric(metrics, "hikaricp_connections_pending"), Math::max);
                    repairing.accumulateAndGet((int) metric(metrics, "eagle_blacklist_repair_active"), Math::max);
                    failures.set((int) metric(metrics, "eagle_blacklist_repair_failures_total") - initial);
                    Thread.sleep(60);
                } while (running.get());
                return true;
            });
            var registrations = pool.submit(() -> {
                var registration = Map.of("username", "blocked-budget", "password", "Password#12345",
                        "phone", "13922558899", "email", email, "nickname", "blocked-budget");
                for (int i = 0; i < 12; i++) {
                    if ("ALL".equals(phase) || "WRITE".equals(phase)) {
                        redis("SREM", "auth:blacklist:EMAIL", email);
                        assertThat(redis("CLIENT", "PAUSE", "125", phase)).isEqualTo("OK");
                    }
                    var result = send(HTTP, postJson(HttpRequest.newBuilder(gate.resolve("/accounts/register")),
                            registration), 500);
                    assertThat(json(result).path("errorCode").asInt()).isEqualTo(11041);
                    // Gateway 注册桶每秒恢复两个名额，避免把限流混入缓存故障样本。
                    Thread.sleep(SERVICES instanceof ProductionServices ? 510 : 100);
                }
                return true;
            });
            try {
                for (int i = 0; i < 24; i++) {
                    String code = "budget_" + phase.toLowerCase(java.util.Locale.ROOT) + "_" + i;
                    var read = authorized(gate, "/system/roles?size=5", token).header("X-Tenant-Id", "t-beta");
                    long start = System.nanoTime();
                    send(HTTP, read, 200);
                    reads.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                    var write = postJson(authorized(gate, "/system/roles", token).header("X-Tenant-Id", "t-beta"),
                            Map.of("roleName", code, "roleCode", code, "roleDesc", "fixture", "sortOrder", 1));
                    start = System.nanoTime();
                    send(HTTP, write, 201);
                    writes.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                    Thread.sleep(SERVICES instanceof ProductionServices ? 250 : 75);
                }
                registrations.get(30, TimeUnit.SECONDS);
            } finally {
                running.set(false);
            }
            observer.get(10, TimeUnit.SECONDS);
        }
        System.out.printf("T13 phase=%s maxActive=%s maxWaiting=%s maxRepairs=%s cacheFailures=%s errors=0%n",
                phase, active, waiting, repairing, failures);
        boolean readOk = report(reads, "read", 300, 800);
        boolean writeOk = report(writes, "write", 500, 1500);
        assertThat(waiting.get()).isZero();
        assertThat(repairing.get()).isLessThanOrEqualTo(4);
        if (phase.equals("DENY")) {
            assertThat(failures.get()).isPositive();
        }
        assertThat(readOk && writeOk).as("普通读写 P95、P99 达标").isTrue();
    }

    private static boolean report(List<Long> samples, String type, int p95, int p99) {
        Collections.sort(samples);
        long a = samples.get((int) Math.ceil(samples.size() * .95) - 1);
        long b = samples.get((int) Math.ceil(samples.size() * .99) - 1);
        System.out.printf("T13 %s n=%d p95=%d p99=%d%n", type, samples.size(), a, b);
        return a <= p95 && b <= p99;
    }
}
