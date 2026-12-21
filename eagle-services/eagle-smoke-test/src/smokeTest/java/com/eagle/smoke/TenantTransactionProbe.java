package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 用独立连接制造确定的 PostgreSQL 锁等待，所有并发写均走实际 HTTP 接口。 */
record TenantTransactionProbe(URI node, String admin) {
    private static final String TENANT = "X-Tenant-Id";

    void verify(URI gateway) throws Exception {
        long account = registerAndAwaitUser(gateway, "pool-probe", "13922220010", "pool@example.invalid");
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            var same = create("race-same", "same", "same.example.org");
            race(sql, same, same, "race-same", 41002);
            race(sql, create("race-id", "first", "one.example.org"),
                    create("race-id", "second", "two.example.org"), "race-id", 41002);
            race(sql, create("race-a", "A", "race.example.org"),
                    create("race-b", "B", "race.example.org"), "race-%", 41003);
            sql.execute("ALTER TABLE sys_role ADD CONSTRAINT smoke_fail_role CHECK (tenant_id <> 'pool-a')");
            try {
                var failed = HTTP.send(owner("pool-a", account).build(), HttpResponse.BodyHandlers.discarding());
                assertThat(failed.statusCode()).isBetween(500, 599);
                assertThat(count(sql, "SELECT count(*) FROM sys_tenant WHERE tenant_id='pool-a'")).isZero();
                assertThat(count(sql, "SELECT count(*) FROM sys_tenant_member WHERE tenant_id='pool-a'")).isZero();
                assertThat(count(sql, "SELECT count(*) FROM sys_role WHERE tenant_id='pool-a'")).isZero();
            } finally {
                sql.execute("ALTER TABLE sys_role DROP CONSTRAINT smoke_fail_role");
            }
            var requests = new ArrayList<HttpRequest>();
            for (String tenant : List.of("pool-a", "pool-b")) {
                send(HTTP, owner(tenant, account), 201);
                conflict(send(HTTP, owner(tenant, account), 409), 41002);
                long manager = findTenantRoleId(gateway, admin, tenant, "admin");
                long user = findTenantRoleId(gateway, admin, tenant, "user");
                for (var ids : List.of(List.of(manager), List.of(user, manager))) {
                    requests.add(putJson(request("/api/tenant/members/" + account + "/roles", tenant),
                            Map.of("roleIds", ids)).build());
                }
            }
            assertThat(count(sql, "SELECT count(*) FROM sys_tenant_member WHERE tenant_id IN ('pool-a','pool-b') AND owner")).isEqualTo(2);
            assertThat(count(sql, "SELECT count(*) FROM sys_role WHERE tenant_id IN ('pool-a','pool-b')")).isEqualTo(4);
            assertThat(count(sql, """
                    SELECT count(*) FROM sys_tenant_member m JOIN sys_tenant_member_role a ON a.member_id=m.id
                    JOIN sys_role r ON r.id=a.role_id AND r.tenant_id=m.tenant_id
                    WHERE m.tenant_id IN ('pool-a','pool-b') AND m.owner AND r.role_code='admin'
                    """)).isEqualTo(2);
            long other = findTenantRoleId(gateway, admin, "pool-b", "user");
            var rejected = send(HTTP, putJson(request("/api/tenant/members/" + account + "/roles", "pool-a"),
                    Map.of("roleIds", List.of(other))), 400);
            assertThat(json(rejected).path("errorCode").asInt()).isEqualTo(20002);
            for (int size : List.of(4, 10)) {
                var batch = new ArrayList<HttpRequest>();
                for (int i = 0; i < size; i++) {
                    batch.add(requests.get(i % 2));
                    batch.add(requests.get(2 + i % 2));
                }
                contend(sql, batch, size);
            }
            assertThat(count(sql, """
                    SELECT count(*) FROM sys_tenant_member m JOIN sys_tenant_member_role a ON a.member_id=m.id
                    LEFT JOIN sys_role r ON a.role_id=r.id AND r.tenant_id=m.tenant_id
                    WHERE m.tenant_id IN ('pool-a','pool-b') AND r.id IS NULL
                    """)).isZero();
            assertThat(SERVICES.applicationLogs().stream().anyMatch(s -> s.contains("Connection is not available"))).isFalse();
        }
    }

    private HttpRequest.Builder request(String path, String tenant) {
        return authorized(node, path, admin).header(TENANT, tenant);
    }

    private HttpRequest.Builder owner(String tenant, long account) {
        return postJson(authorized(node, "/api/tenants", admin),
                Map.of("tenantId", tenant, "name", tenant, "ownerAccountId", account));
    }

    private HttpRequest create(String tenant, String name, String domain) {
        return postJson(authorized(node, "/api/tenants", admin).header("X-Request-Id", UUID.randomUUID().toString()),
                Map.of("tenantId", tenant, "name", name, "domain", domain)).build();
    }

    private static void conflict(HttpResponse<String> response, int code) {
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(json(response).path("errorCode").asInt()).isEqualTo(code);
        assertThat(json(response).path("requestId").asString()).isNotBlank();
    }

    private void race(Statement observer, HttpRequest first, HttpRequest second, String key, int code)
            throws Exception {
        var responses = locked(observer, "LOCK TABLE sys_tenant IN SHARE MODE", List.of(first, second), 0);
        assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(201, 409);
        conflict(responses.stream().filter(r -> r.statusCode() == 409).findFirst().orElseThrow(), code);
        // 模拟首个成功响应丢失后重新提交。
        var winner = responses.stream().filter(r -> r.statusCode() == 201).findFirst().orElseThrow();
        conflict(HTTP.send(winner.request(), HttpResponse.BodyHandlers.ofString()), 41002);
        String match = code == 41003 ? "domain='race.example.org'" : "tenant_id='" + key + "'";
        assertThat(count(observer, "SELECT count(*) FROM sys_tenant WHERE " + match)).isOne();
        assertThat(count(observer, "SELECT count(*) FROM sys_role WHERE tenant_id IN (SELECT tenant_id FROM sys_tenant WHERE "
                + match + ")")).isEqualTo(2);
    }

    private void contend(Statement observer, List<HttpRequest> batch, int size) throws Exception {
        var responses = locked(observer, "SELECT id FROM sys_tenant WHERE tenant_id IN ('pool-a','pool-b') FOR UPDATE", batch, size);
        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200);
    }

    private void normalTraffic(int size) throws Exception {
        var reads = new ArrayList<Long>();
        var writes = new ArrayList<Long>();
        for (int i = 0; i < 24; i++) {
            long start = System.nanoTime();
            send(HTTP, request("/roles?size=5", "race-same"), 200);
            reads.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            start = System.nanoTime();
            send(HTTP, postJson(request("/roles", "race-same"), Map.of("roleCode", "probe_" + size + "_" + i,
                    "roleName", "普通写" + size + "_" + i, "sortOrder", i)), 201);
            writes.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
        latency(reads, 300, 800);
        latency(writes, 500, 1500);
    }

    private static void latency(List<Long> samples, int p95, int p99) {
        Collections.sort(samples);
        long value95 = samples.get((int) Math.ceil(samples.size() * .95) - 1);
        long value99 = samples.get((int) Math.ceil(samples.size() * .99) - 1);
        System.out.printf("S05 %s n=%d p95=%d p99=%d%n", p95 == 300 ? "read" : "write", samples.size(), value95, value99);
        assertThat(value95).isLessThanOrEqualTo(p95);
        assertThat(value99).isLessThanOrEqualTo(p99);
    }

    private List<HttpResponse<String>> locked(Statement observer, String lock, List<HttpRequest> calls, int size)
            throws Exception {
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute(lock);
            var tasks = calls.stream().map(r -> HTTP.sendAsync(r, HttpResponse.BodyHandlers.ofString())).toList();
            String waiting = "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() "
                    + "AND wait_event_type='Lock' AND lower(query) LIKE '%sys_tenant%'";
            await().atMost(Duration.ofSeconds(4)).pollInterval(Duration.ofMillis(25))
                    .until(() -> count(observer, waiting) >= calls.size());
            // 指标抓取也会执行数据库查询。满池时只从独立控制连接观测持连峰值，释放后再读取 Hikari。
            int locked = count(observer, waiting);
            assertThat(locked).isEqualTo(calls.size());
            long start = System.nanoTime();
            try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var control = executor.submit(() -> {
                    if (size > 0) {
                        normalTraffic(size);
                    }
                    return true;
                });
                db.commit();
                var replies = new ArrayList<HttpResponse<String>>();
                for (var task : tasks) {
                    replies.add(task.get(8, TimeUnit.SECONDS));
                }
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                int left = count(observer, waiting);
                System.out.printf("S%02d locked=%d remaining=%d batchMs=%d%n", size > 0 ? 5 : 8, calls.size(), left, ms);
                assertThat(left).isZero();
                assertThat(ms).isLessThan(5000);
                assertThat(control.get(30, TimeUnit.SECONDS)).isTrue();
                if (size > 0) {
                    checkPool(locked);
                }
                return replies;
            }
        }
    }

    private static void checkPool(int locked) throws Exception {
        var endpoint = SERVICES instanceof ProductionServices cluster
                ? cluster.systemManagement() : SERVICES.managementEndpoints().getFirst();
        var request = HttpRequest.newBuilder(endpoint.resolve("/actuator/prometheus")).timeout(Duration.ofSeconds(4));
        var body = send(HTTP, request, 200).body();
        double active = LocalCapacityProbe.metric(body, "hikaricp_connections_active");
        double pending = LocalCapacityProbe.metric(body, "hikaricp_connections_pending");
        double timeouts = LocalCapacityProbe.metric(body, "hikaricp_connections_timeout_total");
        double maximum = LocalCapacityProbe.metric(body, "hikaricp_connections_max");
        System.out.printf("S05 pool locked=%d maximum=%.0f activeAfter=%.0f pendingAfter=%.0f timeouts=%.0f%n",
                locked, maximum, active, pending, timeouts);
        assertThat(maximum).isEqualTo(20);
        assertThat(timeouts).isZero();
        assertThat(pending).isZero();
    }

    private static int count(Statement statement, String query) throws Exception {
        try (var result = statement.executeQuery(query)) {
            assertThat(result.next()).isTrue();
            return result.getInt(1);
        }
    }
}
