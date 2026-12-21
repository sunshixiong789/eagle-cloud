package com.eagle.smoke;

import org.testcontainers.containers.GenericContainer;

import java.net.http.HttpRequest;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 仅用于同机 HA 演练。合成请求序号是唯一关联键，访问日志不采集请求内容、地址或凭据。 */
final class HaLatency {
    private static final ScopedValue<String> TAG = ScopedValue.newInstance();
    private static final Pattern ACCESS = Pattern.compile("([A-Za-z]+-[0-9]+-(?:read|write|quota)) ([0-9]+) ([0-9]+)");
    private static final Pattern PAUSE = Pattern.compile("\\[(\\d+)ms].*Total: (\\d+) ns");
    private final Map<String, ClientTiming> clients = new ConcurrentHashMap<>();

    private record ClientTiming(String entry, long start, long elapsedMs) {}
    private record Access(String entry, long elapsedMs, int status) {}

    static void configure(MonolithServices services) {
        var app = services.applicationGroup(false).getFirst();
        app.withEnv("JAVA_OPTS_APPEND", Objects.requireNonNull(app.getEnvMap().get("JAVA_OPTS_APPEND"))
                        + " -Xlog:safepoint:file=/tmp/probe-pauses.log:timemillis")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_ENABLED", "true")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_DIRECTORY", "/tmp")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_PREFIX", "probe-access")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_SUFFIX", ".log")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_ROTATE", "false")
                .withEnv("SERVER_TOMCAT_ACCESSLOG_PATTERN", "%{X-Eagle-Probe}i %{ms}T %s");
    }

    static void tag(HttpRequest.Builder request) {
        if (TAG.isBound()) {
            request.header("X-Eagle-Probe", TAG.get());
        }
    }

    void request(String key, String entry, Callable<?> operation) throws Exception {
        long start = System.currentTimeMillis();
        long sent = System.nanoTime();
        try {
            ScopedValue.where(TAG, key).call(operation::call);
        } finally {
            var timing = new ClientTiming(entry, start, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent));
            assertThat(clients.putIfAbsent(key, timing)).isNull();
        }
    }

    // 用真实租户行锁校验采样和服务端计时。只阻塞合成满员请求，正常租户在释放锁前必须完成一次读取。
    void calibrate(MonolithServices services, Callable<?> quota, Callable<?> read) throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor(); var db = services.systemDatabase();
             var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("select id from sys_tenant where tenant_id='drill-full' for update");
            var delayed = workers.submit(() -> {
                request("control-1-quota", "A", quota);
                return true;
            });
            try {
                await().atMost(Duration.ofSeconds(5)).until(() -> {
                    try (var rs = sql.executeQuery("""
                            select exists(select 1 from pg_stat_activity where datname=current_database()
                                and pg_backend_pid()=any(pg_blocking_pids(pid)))
                            """)) {
                        return rs.next() && rs.getBoolean(1);
                    }
                });
                request("control-1-read", "A", read);
                sql.execute("select pg_sleep(0.6)");
                assertThat(delayed.isDone()).isFalse();
            } finally {
                db.rollback();
            }
            delayed.get(10, TimeUnit.SECONDS);
        }
        var node = services.applicationGroup(false).getFirst();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var access = access(node, "A");
            assertThat(access).containsKeys("control-1-quota", "control-1-read");
            assertThat(Objects.requireNonNull(access.get("control-1-quota")).elapsedMs()).isGreaterThanOrEqualTo(600);
        });
        System.out.println("DRILL CONTROL blockedQuota=1 independentRead=1");
    }

    // 只用一条控制连接，不借用应用 Hikari 池。一轮至多一条查询在途，慢查询期间不补采。
    void watch(Connection db, AtomicBoolean running) throws Exception {
        db.setNetworkTimeout(Runnable::run, 10000);
        try (var sql = db.prepareStatement("""
                select count(*) filter(where wait_event_type='Lock'),
                       count(*) filter(where wait_event_type='IO'),
                       coalesce(max(extract(epoch from (clock_timestamp()-query_start))*1000)
                                filter(where wait_event_type='Lock'),0)::bigint
                from pg_stat_activity where datname=current_database() and pid<>pg_backend_pid() and state='active'
                """)) {
            int samples = 0;
            long next = System.nanoTime();
            while (running.get()) {
                long start = System.currentTimeMillis();
                long sent = System.nanoTime();
                long lag = TimeUnit.NANOSECONDS.toMillis(sent - next);
                try (var row = sql.executeQuery()) {
                    assertThat(row.next()).isTrue();
                    long rtt = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent);
                    System.out.printf("DRILL SQL %d %d %d %d %d %d%n", start, lag, rtt,
                            row.getInt(1), row.getInt(2), row.getLong(3));
                    samples++;
                }
                next = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
                TimeUnit.MILLISECONDS.sleep(250);
            }
            System.out.println("DRILL SAMPLES " + samples);
        }
    }

    private static Map<String, Access> access(GenericContainer<?> node, String entry) throws Exception {
        var output = node.execInContainer("cat", "/tmp/probe-access.log");
        assertThat(output.getExitCode()).isZero();
        var result = new java.util.HashMap<String, Access>();
        for (String line : output.getStdout().lines().toList()) {
            var match = ACCESS.matcher(line);
            if (match.matches()) {
                var row = new Access(entry, Long.parseLong(match.group(2)), Integer.parseInt(match.group(3)));
                assertThat(result.putIfAbsent(match.group(1), row)).isNull();
            }
        }
        return result;
    }

    void finish(MonolithServices services) throws Exception {
        for (String entry : List.of("A", "B")) {
            var node = services.applicationGroup(entry.equals("B")).getFirst();
            long expected = clients.values().stream().filter(t -> entry.equals(t.entry())).count();
            var rows = await().atMost(Duration.ofSeconds(12)).pollInterval(Duration.ofSeconds(1))
                    .until(() -> access(node, entry), values -> values.size() >= expected);
            assertThat(rows.size()).isEqualTo(expected);
            rows.forEach((key, row) -> {
                var client = Objects.requireNonNull(clients.get(key));
                assertThat(client.entry()).isEqualTo(row.entry());
                System.out.printf("DRILL HTTP %s %s %d %d %d %d%n", key, entry, client.start(),
                        client.elapsedMs(), row.elapsedMs(), row.status());
            });
            var output = node.execInContainer("cat", "/tmp/probe-pauses.log");
            assertThat(output.getExitCode()).isZero();
            int points = 0;
            for (String line : output.getStdout().lines().toList()) {
                var match = PAUSE.matcher(line);
                if (match.find()) {
                    points++;
                    long micros = Long.parseLong(match.group(2)) / 1000;
                    if (micros >= 10000) {
                        System.out.printf("DRILL PAUSE %s %s %d%n", entry, match.group(1), micros);
                    }
                }
            }
            assertThat(points).as("安全点日志可用").isPositive();
            System.out.printf("DRILL JVM %s %d%n", entry, points);
        }
    }
}
