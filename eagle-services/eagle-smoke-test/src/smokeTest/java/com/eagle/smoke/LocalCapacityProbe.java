package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 只通过本轮 Testcontainers 引用注入压力。双副本共用宿主机，不产生物理主机退出结论。 */
final class LocalCapacityProbe {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TENANT = "X-Tenant-Id";
    private static final String BLUE = "drill-blue";
    private static final String RED = "drill-red";
    private static final String QUOTA = "drill-full";
    private static final String ROLES = "/system/roles";
    private static final String FILES = "/system/api/files";
    private static final String MEMBERS = "/system/api/tenant/members";
    private final HaLatency latency = new HaLatency();
    private final Map<Long, String> confirmed = new ConcurrentHashMap<>();
    private final Map<Long, Integer> uploads = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private final AtomicInteger throttled = new AtomicInteger();
    private final String admin;
    private final String blue;
    private final String red;
    private final Map<String, Object> invitation;
    private final JsonNode plan;
    private final long anchor;

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if (!"desktop-linux".equals(System.getenv("DOCKER_CONTEXT")) || System.getenv("DOCKER_HOST") != null) {
            throw new IllegalArgumentException("只允许显式选择本机 Docker Desktop");
        }
        var plan = JSON.readTree(Files.readString(Path.of(args[1])));
        Path temp = Files.createTempDirectory("eagle-capacity-");
        try (SERVICES; HTTP) {
            if (SERVICES instanceof ProductionServices cluster) {
                cluster.startInternalEntry();
            }
            if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
                HaLatency.configure(mono);
            }
            SERVICES.start(temp);
            var fixture = new LocalCapacityProbe(plan);
            fixture.run(mode);
        } finally {
            try (var paths = Files.list(temp)) {
                for (var file : paths.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(temp);
        }
    }

    private LocalCapacityProbe(JsonNode plan) throws Exception {
        this.plan = plan;
        URI gate = SERVICES.gateway();
        awaitAdminAuthorization();
        admin = loginPkce(gate, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
        long account = registerAndAwaitUser(gate, "load-user", "13922220222", "load@example.invalid");
        long other = registerAndAwaitUser(gate, "load-next", "13922220223", "next@example.invalid");
        for (String tenant : List.of(BLUE, RED, QUOTA)) {
            call(postJson(authorized(gate, "/system/api/tenants", admin),
                    Map.of("tenantId", tenant, "name", tenant, "maxMembers", 1)), 201);
            long id = findTenantRoleId(gate, admin, tenant, "admin");
            call(postJson(auth(gate, MEMBERS, tenant),
                    Map.of("accountId", account, "roleIds", List.of(id), "owner", true)), 201);
        }
        invitation = Map.of("accountId", other, "roleIds", List.of(findTenantRoleId(gate, admin, QUOTA, "user")),
                "owner", false);
        String subject = loginPkce(gate, "load-user", "Password#12345");
        blue = accessToken(switchTenant(gate, subject, BLUE));
        red = accessToken(switchTenant(gate, subject, RED));
        anchor = create(gate);
        quota(gate);
        // 仅在这轮一次性数据库内延迟热租户的文件发布。指定大小的样本首次发布回滚，保留真实恢复任务。
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            sql.execute("""
                    create function drill_file() returns trigger language plpgsql as $$
                    begin
                      if octet_length(old.payload)=1025 and old.recovery_attempts=0 then
                        raise exception 'drill retry';
                      end if;
                      if old.tenant_id='drill-red' then perform pg_sleep(0.18); end if;
                      return old;
                    end $$;
                    create trigger drill_file before delete on sys_pending_file_upload
                    for each row execute function drill_file();
                    """);
        }
    }

    private HttpRequest.Builder auth(URI gate, String path, String tenant) {
        return authorized(gate, path, admin).header(TENANT, tenant);
    }

    private static JsonNode call(HttpRequest.Builder request, int expected) throws Exception {
        HaLatency.tag(request);
        var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        var body = JSON.readTree(response.body());
        if (response.statusCode() != expected) {
            System.out.printf("CAP HTTP actual=%d expected=%d%n", response.statusCode(), expected);
        }
        assertThat(response.statusCode()).as("HTTP %s code=%s", response.request().uri().getPath(),
                body.path("errorCode").asString("")).isEqualTo(expected);
        return body;
    }

    private void quota(URI gate) throws Exception {
        assertThat(call(postJson(auth(gate, MEMBERS, QUOTA), invitation), 400).path("errorCode").asInt())
                .isEqualTo(41011);
    }

    private static Map<String, Object> role(String code) {
        return Map.of("roleCode", code, "roleName", code, "roleDesc", "fixture", "sortOrder", 20);
    }

    private long create(URI gate) throws Exception {
        String code = "load_" + sequence.incrementAndGet();
        JsonNode body;
        try {
            body = call(postJson(auth(gate, ROLES, BLUE), role(code)), 201);
        } catch (java.io.IOException | AssertionError failure) {
            System.out.printf("CAP UNCERTAIN code=%s%n", code);
            throw failure;
        }
        long id = body.path("id").asLong();
        assertThat(id).isPositive();
        assertThat(body.path("roleCode").asString()).isEqualTo(code);
        assertThat(confirmed.putIfAbsent(id, code)).isNull();
        return id;
    }

    private void read(URI gate) throws Exception {
        var body = call(auth(gate, ROLES + "/" + anchor, BLUE), 200);
        assertThat(body.path("id").asLong()).isEqualTo(anchor);
        assertThat(body.path("roleCode").asString()).isEqualTo(confirmed.get(anchor));
    }

    private long file(URI gate, String tenant, int bytes) throws Exception {
        String key = UUID.randomUUID().toString();
        int expected = bytes == 1025 ? 202 : 201;
        long id = call(attachment(gate, FILES, admin, tenant, key, bytes), expected).path("id").asLong();
        assertThat(id).isPositive();
        assertThat(uploads.putIfAbsent(id, bytes)).isNull();
        assertThat(call(attachment(gate, FILES, admin, tenant, key, bytes), expected).path("id").asLong())
                .isEqualTo(id);
        return id;
    }

    private void download(URI gate, long id) throws Exception {
        var response = HTTP.send(auth(gate, FILES + "/" + id, BLUE).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("x".repeat(uploads.getOrDefault(id, 0)));
        call(auth(gate, FILES + "/" + id, RED), 404);
    }

    private static int count(Connection db, String query) throws Exception {
        try (var sql = db.createStatement(); var rows = sql.executeQuery(query)) {
            assertThat(rows.next()).isTrue();
            return rows.getInt(1);
        }
    }

    private void reconcile() throws Exception {
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            var roles = new HashMap<Long, String>();
            try (var rows = sql.executeQuery("""
                    select id, role_code from sys_role where tenant_id='drill-blue' and role_code like 'load%'
                    """)) {
                while (rows.next()) {
                    roles.put(rows.getLong(1), rows.getString(2));
                }
            }
            if (!roles.equals(confirmed)) {
                long missing = confirmed.entrySet().stream().filter(e -> !e.getValue().equals(roles.get(e.getKey()))).count();
                long extra = roles.keySet().stream().filter(id -> !confirmed.containsKey(id)).count();
                throw new AssertionError("角色对账不一致 missing=" + missing + " unconfirmed=" + extra);
            }
            var files = new HashMap<Long, Integer>();
            try (var rows = sql.executeQuery("""
                    select id, size from sys_file where tenant_id in ('drill-blue','drill-red') and not deleted
                    """)) {
                while (rows.next()) {
                    files.put(rows.getLong(1), rows.getInt(2));
                }
            }
            assertThat(files).containsExactlyInAnyOrderEntriesOf(uploads);
            assertThat(count(db, "select count(*) from sys_pending_file_upload")).isZero();
            assertThat(count(db, "select count(*) from sys_tenant_member where tenant_id='drill-full'")).isOne();
            int expected = Collections.frequency(uploads.values(), 1025);
            int published = count(db, "select count(distinct file_id) from sys_upload_recovery_log"
                    + " where state='PUBLISHED' and attempt=1");
            assertThat(published).isEqualTo(expected);
            System.out.printf("CAP CHECK roles=%d files=%d recovered=%d missing=0 pending=0%n",
                    roles.size(), files.size(), published);
        }
    }

    private static List<WebSocket> sessions(URI node, String red, String blue) throws Exception {
        var sockets = new ArrayList<WebSocket>();
        String path = SERVICES instanceof ProductionServices ? "/ws-stomp" : "/system/ws-stomp";
        for (String token : List.of(red, red, red, blue)) {
            List<String> messages = new CopyOnWriteArrayList<>();
            var socket = connectStomp(node, token, messages, path);
            boolean reject = sockets.size() == 2 && token.equals(red);
            String expected = reject ? "ERROR" : "CONNECTED";
            await().atMost(Duration.ofSeconds(8)).until(() -> messages.stream().anyMatch(s -> s.startsWith(expected)));
            if (reject) {
                socket.abort();
            } else {
                sockets.add(socket);
            }
        }
        return sockets;
    }

    // 仅锁定演练热租户，形成可复现的在途请求峰值，正常租户的计时和断言不中断。
    private void burst(URI node) throws Exception {
        var pending = new ArrayList<Future<HttpResponse<Void>>>();
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("select id from sys_tenant where tenant_id='drill-red' for update");
            for (int i = 0; i < 18; i++) {
                var request = postJson(auth(node, "/roles", RED), role("spike_" + sequence.incrementAndGet()));
                pending.add(HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.discarding()));
            }
            Thread.sleep(350);
            db.commit();
        }
        int rejected = 0;
        for (var result : pending) {
            var response = result.get(12, TimeUnit.SECONDS);
            assertThat(response.statusCode()).isIn(201, 429);
            if (response.statusCode() == 429) {
                rejected++;
            }
        }
        throttled.addAndGet(rejected);
        System.out.printf("CAP SPIKE requests=18 limited=%d%n", rejected);
    }

    private void pressure(URI gate, URI node, AtomicBoolean running) throws Exception {
        int uploadsBefore = uploads.size();
        int rejectedBefore = throttled.get();
        int queued = 0;
        int cycles = 0;
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            while (running.get()) {
                long start = System.nanoTime();
                file(gate, RED, 1024);
                if (cycles % 60 < 36) {
                    file(gate, RED, 1025);
                }
                if (cycles % 60 == 35) {
                    long control = file(gate, BLUE, 1025);
                    int due = sql.executeUpdate("update sys_pending_file_upload set retry_at=now() where recovery_attempts=0");
                    assertThat(due).isEqualTo(37);
                    queued += due;
                    System.out.printf("CAP QUEUE due=%d control=%d%n", due, control);
                }
                if (cycles % 60 == 40) {
                    assertThat(count(db, "select count(*) from sys_pending_file_upload where tenant_id='drill-blue'"))
                            .as("正常租户的恢复任务必须在热租户积压期间获处理").isZero();
                }
                if (cycles % 30 == 5) {
                    burst(node);
                    if (SERVICES instanceof ProductionServices || ((MonolithServices) SERVICES).clustered()) {
                        slowObjectWrite(gate);
                    }
                }
                cycles++;
                waitUntil(start + TimeUnit.SECONDS.toNanos(1));
            }
            sql.executeUpdate("update sys_pending_file_upload set retry_at=now() where recovery_attempts=0");
            await().atMost(Duration.ofSeconds(70)).until(() -> count(db, "select count(*) from sys_pending_file_upload") == 0);
        }
        int limited = throttled.get() - rejectedBefore;
        System.out.printf("CAP HEAT cycles=%d files=%d retries=%d queued=%d limited=%d%n",
                cycles, uploads.size() - uploadsBefore, uploads.size() - uploadsBefore, queued, limited);
        assertThat(queued).isPositive();
        assertThat(limited).isPositive();
    }

    private void slowObjectWrite(URI gate) throws Exception {
        GenericContainer<?> store = SERVICES instanceof ProductionServices cluster ? cluster.objectStore()
                : ((MonolithServices) SERVICES).objectStore();
        var docker = store.getDockerClient();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            docker.pauseContainerCmd(store.getContainerId()).exec();
            Future<Long> writer;
            long start = System.nanoTime();
            try {
                writer = pool.submit(() -> file(gate, RED, 1026));
                Thread.sleep(650);
                assertThat(writer.isDone()).as("对象存储暂停期间写入不应提前完成").isFalse();
            } finally {
                docker.unpauseContainerCmd(store.getContainerId()).exec();
            }
            writer.get(12, TimeUnit.SECONDS);
            System.out.printf("CAP OBJECT elapsedMs=%d%n", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }

    private static double metric(String body, String name) {
        return body.lines().filter(s -> s.startsWith(name + "{") || s.startsWith(name + " "))
                .mapToDouble(s -> Double.parseDouble(s.substring(s.lastIndexOf(' ') + 1))).sum();
    }

    private static void sample(String phase, int tick, List<URI> management) throws Exception {
        int total = 0;
        int i = 0;
        for (URI endpoint : management) {
            var request = HttpRequest.newBuilder(endpoint.resolve("/actuator/prometheus")).timeout(Duration.ofSeconds(8));
            var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            String s = response.body();
            int max = (int) metric(s, "hikaricp_connections_max");
            total += max;
            double memory = metric(s, "jvm_memory_used_bytes");
            assertThat(memory).isPositive();
            assertThat(s).contains("process_cpu_usage");
            System.out.printf(Locale.ROOT, "CAP JVM %s %d %d cpu=%.5f memory=%.0f active=%.0f pending=%.0f max=%d"
                            + " timeouts=%.0f gcMs=%.1f%n", phase, tick, i++, metric(s, "process_cpu_usage"), memory,
                    metric(s, "hikaricp_connections_active"), metric(s, "hikaricp_connections_pending"), max,
                    metric(s, "hikaricp_connections_timeout_total"), 1000 * metric(s, "jvm_gc_pause_seconds_sum"));
        }
        int pools = SERVICES instanceof ProductionServices ? management.size() * 2 / 3 : management.size();
        assertThat(total).isEqualTo(pools * 20);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement();
             var rows = sql.executeQuery("""
                     select sum(xact_commit), sum(xact_rollback), sum(numbackends),
                            (select count(*) from sys_pending_file_upload)
                     from pg_stat_database where datname like 'eagle%'
                     """)) {
            assertThat(rows.next()).isTrue();
            System.out.printf("CAP DB %s %d commit=%d rollback=%d connections=%d queued=%d%n",
                    phase, tick, rows.getLong(1), rows.getLong(2), rows.getLong(3), rows.getLong(4));
            int capacity = count(db, "show max_connections");
            assertThat(capacity).isGreaterThanOrEqualTo(total + 20);
            if (tick == 0) {
                System.out.printf("CAP POOLS %s maximum=%d postgres=%d%n", phase, total, capacity);
            }
        }
    }

    private static void waitUntil(long deadline) throws InterruptedException {
        long left = deadline - System.nanoTime();
        if (left > 0) {
            TimeUnit.NANOSECONDS.sleep(left);
        }
    }

    private void phase(String name, List<URI> entries, List<URI> management, URI node) throws Exception {
        String key = name.startsWith("remaining") ? "remaining" : name;
        var config = plan.path("phases").path(key);
        int rate = config.path("pairs_per_second").asInt();
        int seconds = config.path("seconds").asInt();
        int pairs = rate * seconds;
        assertThat(pairs).isPositive();
        int workers = plan.path("workers").asInt();
        var pending = new ArrayList<Future<?>>();
        int missed = 0;
        var failures = new AtomicInteger();
        var reads = Collections.synchronizedList(new ArrayList<Long>());
        var writes = Collections.synchronizedList(new ArrayList<Long>());
        var hot = new AtomicBoolean(key.equals("soak") || key.equals("remaining"));
        var sockets = hot.get() ? sessions(node, red, blue) : List.<WebSocket>of();
        System.out.printf("CAP BEGIN %s seconds=%d rate=%d sockets=%d%n", name, seconds, rate, sockets.size());
        System.out.printf(Locale.ROOT, "DRILL LOAD %s systemLoad=%.2f%n", name, systemLoad());
        try (var pool = Executors.newFixedThreadPool(workers);
             var monitors = Executors.newVirtualThreadPerTaskExecutor()) {
            boolean mixed = hot.get();
            Future<?> load = monitors.submit(() -> {
                if (mixed) {
                    pressure(entries.getFirst(), node, hot);
                }
                return true;
            });
            try {
                long start = System.nanoTime();
                var samples = new ArrayList<Future<?>>();
                for (int i = 0; i < pairs; i++) {
                    long deadline = start + TimeUnit.SECONDS.toNanos(i) / rate;
                    waitUntil(deadline);
                    if (load.isDone()) {
                        load.get();
                    }
                    for (var it = pending.iterator(); it.hasNext();) {
                        var job = it.next();
                        if (job.isDone()) {
                            job.get();
                            it.remove();
                        }
                    }
                    if (i % (rate * 15) == 0) {
                        int tick = i / rate;
                        for (var socket : sockets) {
                            assertThat(socket.isInputClosed() || socket.isOutputClosed()).isFalse();
                            socket.sendPing(java.nio.ByteBuffer.allocate(0)).get(2, TimeUnit.SECONDS);
                        }
                        samples.add(monitors.submit(() -> {
                            sample(name, tick, management);
                            return true;
                        }));
                    }
                    long late = System.nanoTime() - deadline;
                    // 不堆积也不补发迟到的请求。保留整段曲线，每个漏发时隙都会使该阶段失败。
                    if (pending.size() > workers - 2 || late >= 1_000_000_000L / rate) {
                        missed++;
                        System.out.printf(Locale.ROOT, "CAP SATURATED %s pair=%d delayMs=%d inFlight=%d systemLoad=%.2f%n",
                                name, i + 1, TimeUnit.NANOSECONDS.toMillis(late), pending.size(),
                                systemLoad());
                        continue;
                    }
                    int index = (i / 4 + i) % entries.size();
                    URI gate = entries.get(index);
                    String entry = name.equals("remainingA") || index == 1 ? "B" : "A";
                    int pair = i + 1;
                    boolean write = i % 4 == 0;
                    pending.add(pool.submit(() -> {
                        long sent = System.nanoTime();
                        try {
                            if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
                                latency.request(name + "-" + pair + "-quota", entry, () -> {
                                    quota(gate);
                                    return true;
                                });
                            } else {
                                quota(gate);
                            }
                        } catch (java.io.IOException | AssertionError failure) {
                            failedRequest(name, pair, "quota", failure, failures);
                        } finally {
                            logSlow(name, pair, "quota", entry, sent);
                        }
                        return true;
                    }));
                    pending.add(pool.submit(() -> {
                        long sent = System.nanoTime();
                        try {
                            if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
                                latency.request(name + "-" + pair + (write ? "-write" : "-read"), entry, () -> {
                                    ordinary(gate, write);
                                    return true;
                                });
                            } else {
                                ordinary(gate, write);
                            }
                            (write ? writes : reads).add((System.nanoTime() - sent + 999999) / 1000000);
                        } catch (java.io.IOException | AssertionError failure) {
                            failedRequest(name, pair, write ? "write" : "read", failure, failures);
                        } finally {
                            logSlow(name, pair, write ? "write" : "read", entry, sent);
                        }
                        return true;
                    }));
                }
                for (var job : pending) {
                    job.get();
                }
                waitUntil(start + TimeUnit.SECONDS.toNanos(seconds));
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                hot.set(false);
                for (var job : samples) {
                    job.get();
                }
                load.get();
                System.out.printf("CAP PHASE %s pairs=%d elapsedMs=%d errors=%d%n",
                        name, pairs - missed, elapsed, failures.get());
                boolean readOk = report(name, "read", reads, 300, 800);
                boolean writeOk = report(name, "write", writes, 500, 1500);
                assertThat(missed).as("漏发请求对").isZero();
                assertThat(failures.get()).as("异常响应").isZero();
                assertThat(reads.size() + writes.size()).isEqualTo(pairs);
                assertThat(readOk && writeOk).as("正常租户读写延迟").isTrue();
            } finally {
                hot.set(false);
                sockets.forEach(WebSocket::abort);
            }
        }
        reconcile();
    }

    private void ordinary(URI gate, boolean write) throws Exception {
        if (write) {
            create(gate);
        } else {
            read(gate);
        }
    }

    private static double systemLoad() {
        return java.lang.management.ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
    }

    private static void logSlow(String name, int pair, String op, String entry, long sent) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent);
        if (elapsed >= 500) {
            System.out.printf(Locale.ROOT, "DRILL SLOW %s pair=%d op=%s entry=%s elapsedMs=%d systemLoad=%.2f%n",
                    name, pair, op, entry, elapsed, systemLoad());
        }
    }

    private static void failedRequest(String name, int pair, String op, Throwable failure, AtomicInteger failures) {
        failures.incrementAndGet();
        System.out.printf("CAP ERROR %s pair=%d op=%s cause=%s%n", name, pair, op, failure.getClass().getSimpleName());
    }

    private static boolean report(String name, String kind, List<Long> timings, long p95Max, long p99Max) {
        assertThat(timings).isNotEmpty();
        Collections.sort(timings);
        long p95 = timings.get((int) Math.ceil(timings.size() * .95) - 1);
        long p99 = timings.get((int) Math.ceil(timings.size() * .99) - 1);
        System.out.printf("CAP RESULT %s %s n=%d p95=%d p99=%d%n", name, kind, timings.size(), p95, p99);
        return p95 <= p95Max && p99 <= p99Max;
    }

    private static List<GenericContainer<?>> group(boolean second) {
        if (SERVICES instanceof ProductionServices cluster) {
            return cluster.applicationGroup(second);
        }
        return ((MonolithServices) SERVICES).applicationGroup(second);
    }

    private void singleGroup(int paused, List<URI> entries, List<URI> nodes, List<URI> management) throws Exception {
        int live = 1 - paused;
        String name = paused == 0 ? "remainingA" : "remainingB";
        var gate = entries.get(live);
        long artifact = file(entries.get(paused), BLUE, 975);
        var stopped = new ArrayList<GenericContainer<?>>();
        long prior = SERVICES instanceof ProductionServices cluster ? cluster.jwksReads(live == 1) : 0L;
        int width = management.size() / 2;
        long start = System.nanoTime();
        try {
            for (var container : group(paused == 1)) {
                container.getDockerClient().pauseContainerCmd(container.getContainerId()).exec();
                stopped.add(container);
            }
            if (SERVICES instanceof ProductionServices cluster) {
                ReliabilityProbe.awaitHealthyRoutes(HTTP, cluster, 1, gate);
            }
            await().atMost(Duration.ofSeconds(120)).ignoreExceptions().untilAsserted(() -> read(gate));
            create(gate);
            read(gate);
            download(gate, artifact);
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            System.out.printf("CAP PAUSE %s verifiedMs=%d%n", name, elapsed);
            assertThat(elapsed).isLessThanOrEqualTo(300000);
            phase(name, List.of(gate), management.subList(live * width, (live + 1) * width), nodes.get(live));
            if (SERVICES instanceof ProductionServices cluster) {
                long reads = cluster.jwksReads(live == 1) - prior;
                System.out.printf("DRILL JWKS %s reads=%d%n", name, reads);
                assertThat(reads).as("旧令牌在存活组刷新 JWK").isPositive();
            }
        } finally {
            for (var container : stopped.reversed()) {
                container.getDockerClient().unpauseContainerCmd(container.getContainerId()).exec();
            }
            if (SERVICES instanceof ProductionServices cluster && stopped.size() == width) {
                // 五分钟超过 Consul 注销周期。恢复组按重新启动处理，不把解冻进程当作已重新注册。
                stopped.forEach(GenericContainer::stop);
                org.testcontainers.lifecycle.Startables.deepStart(stopped.stream()).join();
                entries.set(paused, paused == 0 ? cluster.gateway() : cluster.gatewayPeer());
                nodes.set(paused, paused == 0 ? cluster.system() : cluster.systemPeer());
                management.clear();
                management.addAll(cluster.managementEndpoints());
                ReliabilityProbe.awaitHealthyRoutes(HTTP, cluster, 2);
            }
        }
        for (URI entry : entries) {
            await().atMost(Duration.ofSeconds(90)).ignoreExceptions().untilAsserted(() -> read(entry));
            create(entry);
            download(entry, artifact);
        }
        reconcile();
        System.out.printf("CAP REJOIN %s entries=2%n", name);
    }

    private void run(String mode) throws Exception {
        var gates = new ArrayList<>(List.of(SERVICES.gateway()));
        var nodes = new ArrayList<URI>();
        if (SERVICES instanceof ProductionServices cluster) {
            cluster.startPeers();
            gates.add(cluster.gatewayPeer());
            nodes.add(cluster.system());
            nodes.add(cluster.systemPeer());
            ReliabilityProbe.awaitHealthyRoutes(HTTP, cluster, 2);
        } else {
            var mono = (MonolithServices) SERVICES;
            if (mono.clustered()) {
                gates.add(mono.startPeer());
            }
            nodes.addAll(gates);
        }
        var management = new ArrayList<>(SERVICES.managementEndpoints());
        System.out.printf("CAP START %s groups=%d%n", mode, gates.size());
        for (URI gate : gates) {
            read(gate);
            create(gate);
            download(gate, file(gate, BLUE, 1000));
        }
        sample("warm", 0, management);
        file(gates.getFirst(), RED, 1025);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            assertThat(sql.executeUpdate("update sys_pending_file_upload set retry_at=now()")).isOne();
            await().atMost(Duration.ofSeconds(40)).until(() -> count(db, "select count(*) from sys_pending_file_upload") == 0);
        }
        burst(nodes.getFirst());
        reconcile();
        if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
            var first = gates.getFirst();
            latency.calibrate(mono, () -> {
                quota(first);
                return true;
            }, () -> {
                read(first);
                return true;
            });
            var running = new AtomicBoolean(true);
            try (var db = mono.systemDatabase(); var monitor = Executors.newVirtualThreadPerTaskExecutor()) {
                var sample = monitor.submit(() -> {
                    latency.watch(db, running);
                    return true;
                });
                try {
                    scenarios(gates, nodes, management);
                } finally {
                    running.set(false);
                    sample.get(12, TimeUnit.SECONDS);
                    latency.finish(mono);
                }
            }
        } else {
            scenarios(gates, nodes, management);
        }
        System.out.println("CAP END " + mode);
    }

    private void scenarios(List<URI> gates, List<URI> nodes, List<URI> management) throws Exception {
        // 一个阶段未达门槛仍须采集另一方向的独立结果。对账或资源释放失败则立即停止。
        var failed = new ArrayList<Throwable>();
        var stages = new ArrayList<>(List.of("baseline", "step", "burst"));
        if (gates.size() == 2) {
            stages.addAll(List.of("remainingA", "remainingB"));
        }
        stages.add("soak");
        for (String stage : stages) {
            try {
                if (stage.startsWith("remaining")) {
                    singleGroup(stage.equals("remainingA") ? 0 : 1, gates, nodes, management);
                } else {
                    phase(stage, gates, management, nodes.getFirst());
                }
            } catch (AssertionError | java.util.concurrent.ExecutionException | java.io.IOException
                     | org.awaitility.core.ConditionTimeoutException | java.util.concurrent.TimeoutException failure) {
                System.err.printf("CAP FAILED %s%n", stage);
                failure.printStackTrace(System.err);
                failed.add(failure);
                // 已失败的阶段只能在恢复任务清空且已确认的业务结果完整时继续收集，整轮仍然失败。
                try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
                    sql.executeUpdate("update sys_pending_file_upload set retry_at=now() where recovery_attempts=0");
                    await().atMost(Duration.ofSeconds(70)).until(() ->
                            count(db, "select count(*) from sys_pending_file_upload") == 0);
                }
                reconcile();
            }
        }
        if (!failed.isEmpty()) {
            var result = new AssertionError("存在未通过的负载阶段，禁止签收");
            failed.forEach(result::addSuppressed);
            throw result;
        }
    }
}
