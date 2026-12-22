package com.eagle.smoke;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 仅对本次创建的容器和合成租户注入故障，所有输出只保留聚合结果。 */
final class ReliabilityProbe {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TENANT = "X-Tenant-Id";
    private static final String ROLES = "/system/roles";
    private static final Pattern UNSAFE_LABEL = Pattern.compile(
            "[{,](?:user_?id|event_?id|request_?id|tenant_?id|trace_?id)=", Pattern.CASE_INSENSITIVE);

    private ReliabilityProbe() {}

    static void verify(TenantSmokeEnvironment env, String admin, String alice, long candidate, long role,
                       String requestId, long account, List<URI> systems, URI refresh) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            verifyCorrelation(env, requestId, account);
            for (URI system : systems) {
                send(client, authorized(system, env instanceof ProductionServices ? "/roles" : ROLES, alice), 200);
            }
            if (env instanceof ProductionServices cluster) {
                send(client, authorized(cluster.gatewayPeer(), ROLES, alice), 200);
                send(client, HttpRequest.newBuilder(refresh.resolve("/oauth2/jwks")).timeout(Duration.ofSeconds(10)), 200);
            }
            verifyRecovery(env);
            var entry = env.gateway();
            for (int i = 0; i < 5; i++) {
                send(client, authorized(entry, ROLES, alice), 200);
            }
            var reads = new ArrayList<Long>();
            var writes = new ArrayList<Long>();
            try (var workers = Executors.newFixedThreadPool(2)) {
                for (int i = 0; i < 80; i++) {
                    int index = i;
                    var limited = workers.submit(() -> send(client, post(entry, "/system/api/tenant/members", admin,
                            "t-beta", Map.of("accountId", candidate, "roleIds", List.of(role), "owner", false)), 400));
                    var healthy = workers.submit(() -> {
                        if (index % 4 == 0) {
                            writes.add(send(client, post(entry, ROLES, admin, "t-alpha",
                                    role("load_" + index)), 201));
                        } else {
                            reads.add(send(client, authorized(entry, ROLES, alice), 200));
                        }
                        return true;
                    });
                    limited.get(20, TimeUnit.SECONDS);
                    healthy.get(20, TimeUnit.SECONDS);
                }
            }
            try (var db = env.systemDatabase()) {
                assertThat(count(db, "SELECT count(*) FROM sys_tenant_member WHERE tenant_id='t-beta'")).isOne();
                checkWrites(db);
            }
            report("read", reads, 300, 800);
            report("write", writes, 500, 1500);
            System.out.println("P1_EVIDENCE mixed quotaRejected=80 success=80 errors=0");
            List<URI> ports = env instanceof ProductionServices cluster
                    ? List.of(cluster.auth(), cluster.authPeer(), cluster.system(), cluster.systemPeer(),
                            cluster.gateway(), cluster.gatewayPeer()) : systems;
            for (URI port : ports) {
                assertThat(get(client, port, "prometheus").statusCode()).as("业务端口不得暴露指标").isIn(401, 403, 404);
            }
            verifyProbes(client, env);
        }
    }

    private record CacheSample(String region, String pattern, int ttl) {}

    static void verifyCache(TenantSmokeEnvironment env, HttpClient client, String admin, String alice) throws Exception {
        var samples = List.of(
                new CacheSample("DICT_TYPE", "*DICT_TYPE::v5:NOTICE_TYPE:*", 1800),
                new CacheSample("DICT_TYPES", "*DICT_TYPES::v5:2:*NOTICE_TYPE*", 1800),
                new CacheSample("DASHBOARD_STATS", "*t:t-alpha:DASHBOARD_STATS::v4", 300),
                new CacheSample("ANNOUNCEMENT_ACTIVE", "*t:t-alpha:announcement:active:v2:"
                        + MultiTenancySmokeTest.activeRevision(), 60),
                new CacheSample("ANNOUNCEMENT_CURSOR", "*t:t-alpha:announcement:cursor:v3:*", 10));
        // 仅清理本次临时 Redis 中的五个合成样本，避免既有键的年龄污染预热耗时。
        for (var sample : samples) {
            String existing = sampleKey(env, sample);
            if (!existing.isEmpty()) {
                var result = env.cache().execInContainer("redis-cli", "--no-auth-warning", "-a",
                        env.cachePassword(), "DEL", existing);
                assertThat(result.getExitCode()).isZero();
                assertThat(result.getStdout().strip()).isIn("0", "1");
            }
        }
        long start = System.nanoTime();
        send(client, authorized(env.gateway(), "/system/dicts/type/NOTICE_TYPE", alice), 200);
        send(client, authorized(env.gateway(), "/system/dicts/types?dictTypes=NOTICE_TYPE,OPERATION_TYPE", alice), 200);
        send(client, authorized(env.gateway(), "/system/dashboard/stats", admin).header(TENANT, "t-alpha"), 200);
        send(client, authorized(env.gateway(), "/system/announcements/unread-count", alice), 200);
        for (var sample : samples) {
            String key = sampleKey(env, sample);
            assertThat(key).as(sample.region()).isNotEmpty();
            // 来源编号从真正命中的键独立识别，两个 1800 秒的区域不能只靠 TTL 区分。
            int source = cacheSource(key);
            var result = env.cache().execInContainer("redis-cli", "--no-auth-warning", "-a",
                    env.cachePassword(), "TTL", key);
            assertThat(result.getExitCode()).isZero();
            long ttl = Long.parseLong(result.getStdout().strip());
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(source).isEqualTo(samples.indexOf(sample) + 1);
            assertThat(elapsed).isLessThan(8000L);
            assertThat(ttl).as(sample.region()).isBetween(sample.ttl() - elapsed / 1000 - 2, (long) sample.ttl());
            System.out.printf("P1_EVIDENCE cache region=%s source=%d ttlSeconds=%d remainingSeconds=%d warmupMs=%d toleranceSeconds=2%n",
                    sample.region(), source, sample.ttl(), ttl, elapsed);
        }
    }

    private static String sampleKey(TenantSmokeEnvironment env, CacheSample sample) throws Exception {
        var keys = env.cache().execInContainer("redis-cli", "--no-auth-warning", "-a", env.cachePassword(),
                "--scan", "--pattern", sample.pattern());
        assertThat(keys.getExitCode()).isZero();
        String key = keys.getStdout().strip();
        assertThat(key.contains("\n")).as(sample.region()).isFalse();
        return key;
    }

    private static int cacheSource(String key) {
        if (key.contains("DICT_TYPE::v5:")) return 1;
        if (key.contains("DICT_TYPES::v5:")) return 2;
        if (key.endsWith("DASHBOARD_STATS::v4")) return 3;
        if (key.contains("announcement:active:v2:")) return 4;
        if (key.contains("announcement:cursor:v3:")) return 5;
        throw new IllegalStateException("未知的缓存区域");
    }

    private static void verifyCorrelation(TenantSmokeEnvironment env, String requestId, long account) throws Exception {
        try (var db = env.authDatabase(); var statement = db.prepareStatement("""
                SELECT payload::jsonb #>> '{identity,eventId}' FROM outbox_record
                WHERE record_key=? AND handler_id='auth.account.registered'
                """)) {
            statement.setString(1, "account-" + account);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                String id = rows.getString(1);
                assertThat(id).isNotBlank();
                var logs = env.applicationLogs();
                boolean original = logs.stream().flatMap(String::lines)
                        .anyMatch(line -> line.contains(id) && line.contains(requestId));
                boolean delivered = logs.stream().flatMap(String::lines)
                        .anyMatch(line -> line.contains(id) && line.contains("事件处理成功"));
                assertThat(original).as("HTTP request -> Outbox event").isTrue();
                assertThat(delivered).as("Outbox event -> consumer").isTrue();
            }
        }
        System.out.println("P1_EVIDENCE correlation requestToEvent=true eventToConsumer=true");
    }

    private static void verifyRecovery(TenantSmokeEnvironment env) throws Exception {
        try (var db = env.systemDatabase(); var statement = db.createStatement()) {
            // 先前的认领已超时。第一个任务故意失败，校验另一租户的任务仍能完成。
            statement.execute("ALTER TABLE sys_file ADD CONSTRAINT p1_publish CHECK (id<>980001 OR deleted)");
            try {
                String bucket = env instanceof ProductionServices ? "smoke-files" :
                        env instanceof MonolithServices mono && mono.clustered() ? "shared-files" : "eagle-dev-files";
                try (var seed = db.prepareStatement("""
                        INSERT INTO sys_file(id, tenant_id, deleted, create_time, size, version, bucket,
                                             object_key, original_name, uploaded_by, content_type)
                        VALUES (?, ?, true, now(), 2, 0, ?, ?, 'fixture.txt', '72', 'text/plain')
                        """)) {
                    for (int i = 1; i <= 2; i++) {
                        seed.setLong(1, 980000L + i);
                        seed.setString(2, i == 1 ? "t-alpha" : "t-beta");
                        seed.setString(3, bucket);
                        seed.setString(4, (i == 1 ? "t-alpha" : "t-beta") + "/p1.txt");
                        seed.executeUpdate();
                    }
                }
                statement.executeUpdate("""
                        INSERT INTO sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version,recovery_attempts)
                        SELECT tenant_id,id,decode('4f4b','hex'),now()-interval '1 hour',now(),0,1
                        FROM sys_file WHERE id IN (980001,980002) ORDER BY id
                        """);
                await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> {
                    assertThat(count(db, "SELECT count(*) FROM sys_file WHERE id=980002 AND NOT deleted")).isOne();
                    assertThat(count(db, "SELECT count(*) FROM sys_pending_file_upload WHERE file_id=980001 AND recovery_attempts=2")).isOne();
                });
            } finally {
                statement.execute("ALTER TABLE sys_file DROP CONSTRAINT p1_publish");
            }
            statement.executeUpdate("UPDATE sys_pending_file_upload SET retry_at=now()-interval '1 hour' WHERE file_id=980001");
            await().atMost(Duration.ofSeconds(40)).untilAsserted(() ->
                    assertThat(count(db, "SELECT count(*) FROM sys_file WHERE id IN (980001,980002) AND NOT deleted")).isEqualTo(2));
            assertThat(count(db, "SELECT count(*) FROM sys_upload_recovery_log WHERE state='PUBLISHED' AND file_id IN (980001,980002)")).isEqualTo(2);
            assertThat(count(db, "SELECT count(*) FROM sys_upload_recovery_log WHERE state='CLAIMED' AND file_id IN (980001,980002)")).isEqualTo(3);
        }
        System.out.println("P1_EVIDENCE recovery claims=3 published=2 tenants=2");
    }

    static void afterExit(TenantSmokeEnvironment env, String token, long start) throws Exception {
        try (var client = HttpClient.newHttpClient(); var db = env.systemDatabase()) {
            checkWrites(db);
            send(client, post(env.gateway(), ROLES, token, "t-alpha", role("recovered")), 201);
            assertThat(count(db, "SELECT count(*) FROM sys_role WHERE tenant_id='t-alpha' AND role_code='recovered'")).isOne();
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(elapsed).isLessThanOrEqualTo(300000);
            System.out.printf("P1_EVIDENCE exit confirmed=20 lost=0 newWrites=1 elapsedMs=%d%n", elapsed);
            var reads = new ArrayList<Long>();
            for (int i = 0; i < 30; i++) {
                reads.add(send(client, authorized(env.gateway(), ROLES, token).header(TENANT, "t-alpha"), 200));
            }
            report("remaining", reads, 300, 800);
            env.checkPreviousVersion(token);
            checkWrites(db);
            assertThat(count(db, "SELECT count(*) FROM sys_role WHERE tenant_id='t-alpha' AND role_code='prior_version'")).isOne();
            if (env instanceof ProductionServices cluster) {
                awaitHealthyRoutes(client, cluster, 1);
            }
            var current = CandidateDiagnostics.send(client, authorized(env.gateway(), ROLES + "/query?roleCode=prior_version", token)
                    .header(TENANT, "t-alpha").build(), HttpResponse.BodyHandlers.ofString());
            assertThat(current.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(current.body()).path("content").valueStream().map(r -> r.path("roleCode").asString()))
                    .contains("prior_version");
            System.out.println("P1_EVIDENCE rollback previousWrite=1 currentRead=200");
        }
    }

    static void previousWrite(URI entry, String token, boolean monolith) throws Exception {
        String path = monolith ? ROLES : "/roles";
        try (var client = HttpClient.newHttpClient()) {
            send(client, authorized(entry, path, token).header(TENANT, "t-alpha"), 200);
            send(client, post(entry, path, token, "t-alpha", role("prior_version")), 201);
        }
    }

    private static void checkWrites(Connection db) throws Exception {
        assertThat(count(db, """
                SELECT count(DISTINCT role_code) FROM sys_role WHERE tenant_id='t-alpha'
                AND role_code IN (SELECT 'load_'||n FROM generate_series(0,76,4) n)
                """)).isEqualTo(20);
        assertThat(count(db, "SELECT count(*) FROM sys_role WHERE tenant_id='t-beta' AND role_code LIKE 'load_%'")).isZero();
    }

    private static long count(Connection db, String query) throws Exception {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(query)) {
            assertThat(rows.next()).isTrue();
            return rows.getLong(1);
        }
    }

    private static Map<String, Object> role(String code) {
        return Map.of("roleCode", code, "roleName", code, "roleDesc", "fixture", "sortOrder", 20);
    }

    private static HttpRequest.Builder authorized(URI entry, String path, String token) {
        return HttpRequest.newBuilder(entry.resolve(path)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token);
    }

    private static HttpRequest.Builder post(URI entry, String path, String token, String tenant, Map<String, Object> body) {
        return authorized(entry, path, token).header(TENANT, tenant).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    }

    private static long send(HttpClient client, HttpRequest.Builder builder, int status) throws Exception {
        long start = System.nanoTime();
        var response = CandidateDiagnostics.send(client, builder.build(), HttpResponse.BodyHandlers.ofString());
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(response.statusCode()).as("HTTP %s", response.uri().getPath()).isEqualTo(status);
        if (status == 400) {
            assertThat(JSON.readTree(response.body()).path("errorCode").asInt()).isEqualTo(41011);
        }
        return elapsed;
    }

    private static void report(String phase, List<Long> sample, long p95Limit, long p99Limit) {
        sample.sort(Long::compare);
        long p95 = sample.get((int) Math.ceil(.95 * sample.size()) - 1);
        long p99 = sample.get((int) Math.ceil(.99 * sample.size()) - 1);
        System.out.printf("P1_EVIDENCE %s n=%d p95Ms=%d p99Ms=%d%n", phase, sample.size(), p95, p99);
        assertThat(p95).isLessThanOrEqualTo(p95Limit);
        assertThat(p99).isLessThanOrEqualTo(p99Limit);
    }

    private static HttpResponse<String> get(HttpClient client, URI entry, String path) throws Exception {
        return CandidateDiagnostics.send(client, HttpRequest.newBuilder(entry.resolve("/actuator/" + path))
                .timeout(Duration.ofSeconds(45)).build(), HttpResponse.BodyHandlers.ofString());
    }

    // 本地就绪早于注册中心下一次轮询。用无副作用的读请求确认实际入口恢复，绝不重试发令牌。
    static void awaitHealthyRoutes(HttpClient client, ProductionServices cluster, int count) {
        awaitHealthyRoutes(client, cluster, count, cluster.gateway());
    }

    static void awaitHealthyRoutes(HttpClient client, ProductionServices cluster, int count, URI entry) {
        long start = System.nanoTime();
        awaitRegisteredRoutes(client, cluster, count, entry);
        System.out.printf("P1_EVIDENCE discovery replicasPerService=%d elapsedMs=%d%n",
                count, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    static void awaitRegisteredRoutes(HttpClient client, ProductionServices cluster, int count, URI entry) {
        long before = System.nanoTime();
        CandidateDiagnostics.mark("registration count=" + count);
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            for (String service : List.of("auth", "system", "gateway-server")) {
                URI uri = cluster.consul().resolve("/v1/health/service/" + service + "?passing=true");
                var response = CandidateDiagnostics.send(client, HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                var healthy = JSON.readTree(response.body());
                assertThat(healthy.size()).as(service).isEqualTo(count);
                assertThat(healthy.valueStream().map(n -> n.path("Service").path("Address").asString()))
                        .doesNotContain("").doesNotHaveDuplicates();
            }
            send(client, HttpRequest.newBuilder(entry.resolve("/oauth2/jwks"))
                    .timeout(Duration.ofSeconds(10)), 200);
        });
        CandidateDiagnostics.elapsed("registered count=" + count, before);
    }

    private static void verifyProbes(HttpClient client, TenantSmokeEnvironment env) throws Exception {
        var instances = env.managementEndpoints();
        int connections = 0;
        for (var node : instances) {
            assertThat(get(client, node, "health/readiness").statusCode()).isEqualTo(200);
            assertThat(get(client, node, "env").statusCode()).as("禁止暴露环境变量").isIn(401, 403, 404);
            var scrape = get(client, node, "prometheus");
            assertThat(scrape.statusCode()).isEqualTo(200);
            String metrics = scrape.body();
            assertThat(metrics.contains("http_server_requests_seconds_bucket")).as("HTTP histogram %s", node).isTrue();
            assertThat(UNSAFE_LABEL.matcher(metrics).find()).isFalse();
            for (String line : metrics.lines().filter(l -> l.startsWith("hikaricp_connections_max{")).toList()) {
                int max = (int) Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
                assertThat(max).isEqualTo(20);
                connections += max;
            }
        }
        try (var db = env.systemDatabase()) {
            long capacity = count(db, "SHOW max_connections");
            int pools = env instanceof ProductionServices ? 4 : instances.size();
            assertThat(connections).as("Hikari connections").isEqualTo(20 * pools);
            assertThat(capacity - connections).isGreaterThanOrEqualTo(20);
            System.out.printf("P1_EVIDENCE pools count=%d maximum=%d dbMaximum=%d%n", pools, connections, capacity);
        }
        if (env instanceof ProductionServices cluster) {
            awaitHealthyRoutes(client, cluster, 2);
        }
        var redis = env.cache();
        var docker = redis.getDockerClient();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            docker.pauseContainerCmd(redis.getContainerId()).exec();
            try {
                var probes = instances.stream().map(node -> executor.submit(() ->
                        get(client, node, "health/readiness").statusCode())).toList();
                for (var node : instances) {
                    assertThat(get(client, node, "health/liveness").statusCode()).isEqualTo(200);
                }
                for (var result : probes) {
                    assertThat(result.get(48, TimeUnit.SECONDS)).isEqualTo(503);
                }
            } finally {
                docker.unpauseContainerCmd(redis.getContainerId()).exec();
            }
        }
        await().atMost(Duration.ofSeconds(45)).ignoreExceptions().untilAsserted(() -> {
            for (var node : instances) {
                assertThat(get(client, node, "health/readiness").statusCode()).isEqualTo(200);
            }
        });
        if (env instanceof ProductionServices cluster) {
            awaitHealthyRoutes(client, cluster, 2);
        }
        System.out.printf("P1_EVIDENCE probes instances=%d histogram=true isolated=true ready=200,503,200 live=200%n", instances.size());
    }
}
