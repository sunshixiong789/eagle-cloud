package com.eagle.smoke;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@DisplayName("生产配置下的跨服务冒烟测试")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductionSmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REDIRECT_URI = "http://localhost:8080/auth/oauth2/callback";
    private static final String AUTH_EXCHANGE = "prod_eagle_auth_events";
    private static final String REGISTRATION_QUEUE = AUTH_EXCHANGE + ".system_account_registered";
    private static final long RETRY_ACCOUNT_ID = 900001L;
    private static final long DELETED_ACCOUNT_ID = 900002L;
    private static final long BLOCKED_ACCOUNT_ID = 900003L;
    private static final long CONCURRENT_DELETED_ACCOUNT_ID = 900004L;

    @AutoClose
    private static final ProductionServices SERVICES = new ProductionServices();

    @AutoClose
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeAll
    static void startServices(@TempDir Path workDir) throws IOException, InterruptedException {
        SERVICES.start(workDir);
    }

    @Test
    @DisplayName("单租户模式从网关创建业务租户，PostgreSQL 中的 Owner 引用本租户管理员")
    void shouldProvisionOwnerInsideTargetTenantWhenMultiTenancyIsDisabled() throws Exception {
        awaitAdminAuthorization();
        URI gateway = SERVICES.gateway();
        String token = userToken(gateway);
        String sync = serviceToken("auth-to-system", "users.sync", SERVICES.authToSystemSecret());
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", token),
                Map.of("tenantId", "prepared", "name", "预创建租户", "ownerAccountId", 900015L)), 404);
        send(HTTP, postJson(authorized(SERVICES.system(), "/internal/users/from-account", sync),
                Map.of("accountId", 900015L, "username", "owner-ready")), 204);
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", token),
                Map.of("tenantId", "prepared", "name", "预创建租户", "ownerAccountId", 900015L)), 201);
        try (var connection = SERVICES.systemDatabase(); var sql = connection.createStatement()) {
            try (var rows = sql.executeQuery("select role_code from sys_role where tenant_id='prepared' order by role_code")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("admin");
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("user");
                assertThat(rows.next()).isFalse();
            }
            try (var rows = sql.executeQuery("""
                    select r.tenant_id, r.role_code from sys_tenant_member m
                    join sys_tenant_member_role mr on mr.member_id = m.id join sys_role r on r.id = mr.role_id
                    where m.tenant_id = 'prepared' and m.account_id = 900015 and m.owner
                    """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("prepared");
                assertThat(rows.getString(2)).isEqualTo("admin");
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    @DisplayName("单租户注册同步遇到默认租户满额时返回配额错误并回滚用户与成员")
    void shouldRollBackRegistrationWhenDefaultTenantQuotaIsFull() throws Exception {
        awaitAdminAuthorization();
        String token = serviceToken("auth-to-system", "users.sync", SERVICES.authToSystemSecret());
        try (var connection = SERVICES.systemDatabase(); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                    update sys_tenant set max_members = (select count(*) from sys_tenant_member
                    where tenant_id='0' and status='ACTIVE') where tenant_id='0'
                    """);
            try {
                var response = send(HTTP, postJson(authorized(SERVICES.system(), "/internal/users/from-account", token),
                        Map.of("accountId", 900016L, "username", "quota-regression")), 400);
                assertThat(json(response).path("errorCode").asInt()).isEqualTo(41011);
                try (var rows = sql.executeQuery("""
                        select (select count(*) from sys_user where account_id=900016)
                             + (select count(*) from sys_tenant_member where account_id=900016)
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong(1)).isZero();
                }
            } finally {
                sql.executeUpdate("update sys_tenant set max_members=null where tenant_id='0'");
            }
        }
    }

    @Test
    @DisplayName("三服务隔离管理端口健康/就绪/Prometheus 可用，业务端口不暴露 Actuator，且输出 ECS JSON 日志")
    void shouldExposeHealthAndProductionRuntime() throws IOException, InterruptedException {
        for (URI management : List.of(
                SERVICES.authManagement(), SERVICES.systemManagement(), SERVICES.gatewayManagement())) {
            assertThat(getJson(management, "/actuator/health").path("status").asString()).isEqualTo("UP");
            assertThat(getJson(management, "/actuator/health/readiness").path("status").asString()).isEqualTo("UP");
            String prometheus = send(HTTP, request(management, "/actuator/prometheus"), 200).body();
            assertThat(prometheus).contains("jvm_memory_used_bytes");
        }
        send(HTTP, request(SERVICES.gateway(), "/actuator/prometheus"), 404);
        send(HTTP, request(SERVICES.gateway(), "/actuator/health"), 404);

        assertThat(getJson(SERVICES.auth(), "/.well-known/openid-configuration").path("issuer").asString())
                .isEqualTo(ProductionServices.AUTH_ISSUER);
        assertThat(SERVICES.authLogs())
                .contains("异步执行器初始化完成(虚拟线程)")
                .contains("\"@timestamp\"")
                .contains("\"service\":{\"name\":\"auth\"");
        assertThat(SERVICES.systemLogs())
                .contains("异步执行器初始化完成(虚拟线程)")
                .contains("\"@timestamp\"")
                .contains("\"service\":{\"name\":\"system\"");
        assertThat(SERVICES.gatewayLogs())
                .contains("\"@timestamp\"")
                .contains("\"service\":{\"name\":\"gateway-server\"")
                .doesNotContain("LoadBalancerCaffeineWarnLogger");
    }

    @Test
    @DisplayName("管理员注册产生一条按账号排序的 Outbox 记录并完成投递")
    void shouldCompleteBootstrapRegistrationInOutbox() {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            try (var connection = SERVICES.authDatabase(); var statement = connection.createStatement();
                 var rows = statement.executeQuery("""
                         SELECT r.status FROM outbox_record r JOIN auth_account a
                           ON r.record_key = 'account-' || a.id
                         WHERE a.bootstrap_admin AND r.handler_id = 'auth.account.registered'
                           AND r.payload::jsonb #>> '{identity,eventId}' IS NOT NULL
                         """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("COMPLETED");
                assertThat(rows.next()).isFalse();
            }
        });
    }

    @Test
    @DisplayName("HTTP 删除先到时，之后重复的 MQ 和 HTTP 注册都不能重建用户")
    void shouldKeepAccountDeletedAcrossDeliveryChannels() throws IOException, InterruptedException, SQLException {
        String token = serviceToken("auth-to-system", "users.sync", SERVICES.authToSystemSecret());
        String userPath = "/internal/users/from-account";
        send(HTTP, authorized(SERVICES.system(), userPath + "/" + DELETED_ACCOUNT_ID, token).DELETE(), 204);

        String eventId = UUID.randomUUID().toString();
        var payload = Map.of("eventId", eventId, "accountId", DELETED_ACCOUNT_ID, "username", "smoke-deleted-user");
        var idleQueue = await().atMost(Duration.ofSeconds(30)).until(ProductionSmokeTest::registrationQueue,
                queue -> acknowledged(queue) > 0 && queue.path("messages").asLong() == 0);
        long before = acknowledged(idleQueue);
        publishRegistration(eventId, JSON.writeValueAsString(payload));
        publishRegistration(eventId, JSON.writeValueAsString(payload));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertRegistrationAcknowledged(before + 2));
        send(HTTP, postJson(authorized(SERVICES.system(), userPath, token), payload), 204);

        try (var connection = SERVICES.systemDatabase();
             var statement = connection.prepareStatement("SELECT 1 FROM sys_user WHERE account_id = ?")) {
            statement.setLong(1, DELETED_ACCOUNT_ID);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    @DisplayName("注册等待同账号的删除事务提交，随后读取删除标记")
    void shouldWaitForConcurrentDeletionBeforeRegistering() throws IOException, InterruptedException, SQLException {
        String token = serviceToken("auth-to-system", "users.sync", SERVICES.authToSystemSecret());
        try (var connection = SERVICES.systemDatabase(); var statement = connection.prepareStatement(
                "INSERT INTO sys_account_lifecycle (account_id, deleted) VALUES (?, true)")) {
            connection.setAutoCommit(false);
            statement.setLong(1, CONCURRENT_DELETED_ACCOUNT_ID);
            assertThat(statement.executeUpdate()).isEqualTo(1);

            var request = postJson(authorized(SERVICES.system(), "/internal/users/from-account", token),
                    Map.of("accountId", CONCURRENT_DELETED_ACCOUNT_ID, "username", "smoke-concurrent-deletion"));
            var response = HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.discarding());
            await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(response).isNotDone());
            connection.commit();
            await().atMost(Duration.ofSeconds(10)).until(response::isDone);
            assertThat(response.join().statusCode()).isEqualTo(204);
        }
        try (var connection = SERVICES.systemDatabase();
             var statement = connection.prepareStatement("SELECT 1 FROM sys_user WHERE account_id = ?")) {
            statement.setLong(1, CONCURRENT_DELETED_ACCOUNT_ID);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isFalse();
            }
        }
    }

    @Test
    @DisplayName("归档退役的改号失败记录后，引擎投递同键的删除事件")
    void shouldDeliverDeletionAfterArchivingRetiredPhoneChange() throws IOException, InterruptedException, SQLException {
        String token = serviceToken("auth-to-system", "users.sync", SERVICES.authToSystemSecret());
        var registration = postJson(authorized(SERVICES.system(), "/internal/users/from-account", token),
                Map.of("accountId", BLOCKED_ACCOUNT_ID, "username", "smoke-blocked-user"));
        send(HTTP, registration, 204);

        String failedId = UUID.randomUUID().toString();
        String deletionId = UUID.randomUUID().toString();
        // 模拟已用完退避预算的历史记录，让末次投递真实经过 RabbitMQ 的不可路由返回。
        insertOutboxRecord(failedId, "phone-changed", "AccountPhoneChangedEvent",
                JSON.writeValueAsString(Map.of("accountId", BLOCKED_ACCOUNT_ID, "phone", "13900000000")), 10, 8);
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(outboxStatus(failedId)).isEqualTo("FAILED"));
        insertOutboxRecord(deletionId, "deleted", "AccountDeletedEvent",
                JSON.writeValueAsString(Map.of("accountId", BLOCKED_ACCOUNT_ID)), 0, 0);

        await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outboxStatus(deletionId)).isEqualTo("NEW"));
        assertThat(archivePhoneChange(deletionId)).isZero();
        assertThat(archivePhoneChange(failedId)).isEqualTo(1L);
        assertThat(archivePhoneChange(failedId)).isZero();
        try (var connection = SERVICES.authDatabase(); var statement = connection.prepareStatement("""
                SELECT handler_id, reason FROM eagle_outbox_retired_record
                WHERE record_id = ? AND record_data #>> '{payload}' IS NOT NULL
                  AND (record_data ->> 'payload')::jsonb ->> 'accountId' = ?
                """)) {
            statement.setString(1, failedId);
            statement.setString(2, Long.toString(BLOCKED_ACCOUNT_ID));
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualTo("auth.account.phone-changed");
                assertThat(rows.getString(2)).isEqualTo("smoke: no subscribers for phone changes");
            }
        }
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(outboxStatus(deletionId)).isEqualTo("COMPLETED"));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            try (var connection = SERVICES.systemDatabase();
                 var statement = connection.prepareStatement("SELECT 1 FROM sys_user WHERE account_id = ?")) {
                statement.setLong(1, BLOCKED_ACCOUNT_ID);
                try (var rows = statement.executeQuery()) {
                    assertThat(rows.next()).isFalse();
                }
            }
        });
    }

    private static void insertOutboxRecord(String id, String handler, String type, String payload,
                                           int ageSeconds, int failureCount) throws SQLException {
        try (var connection = SERVICES.authDatabase(); var statement = connection.prepareStatement("""
                INSERT INTO outbox_record (id, status, record_key, record_type, payload, created_at,
                    next_retry_at, failure_count, partition_no, handler_id)
                VALUES (?, 'NEW', ?, ?, ?, CURRENT_TIMESTAMP - ? * INTERVAL '1 second', CURRENT_TIMESTAMP,
                    ?, (SELECT min(partition_number) FROM outbox_partition), ?)
                """)) {
            statement.setString(1, id);
            statement.setString(2, "account-" + BLOCKED_ACCOUNT_ID);
            statement.setString(3, "com.eagle.auth.core.domain.event." + type);
            statement.setString(4, payload);
            statement.setInt(5, ageSeconds);
            statement.setInt(6, failureCount);
            statement.setString(7, "auth.account." + handler);
            assertThat(statement.executeUpdate()).isEqualTo(1);
        }
    }

    private static long archivePhoneChange(String id) throws SQLException {
        try (var connection = SERVICES.authDatabase(); var statement = connection.prepareStatement(
                "SELECT eagle_archive_retired_phone_change(?, ?)")) {
            statement.setString(1, id);
            statement.setString(2, "smoke: no subscribers for phone changes");
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getLong(1);
            }
        }
    }

    private static String outboxStatus(String id) throws SQLException {
        try (var connection = SERVICES.authDatabase(); var statement = connection.prepareStatement(
                "SELECT status FROM outbox_record WHERE id = ?")) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getString(1);
            }
        }
    }

    @Test
    @DisplayName("Gateway 使用 Consul 的 CORS 配置并注册服务，拒绝内部路径并校验 WebSocket 跨域")
    void shouldUseConsulAndBlockInternalRoutes() throws Exception {
        var preflight = request(SERVICES.gateway(), "/system/monitor/online-users")
                .header("Origin", ProductionServices.CORS_ORIGIN)
                .header("Access-Control-Request-Method", "GET")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody());
        assertThat(send(HTTP, preflight, 200).headers().firstValue("Access-Control-Allow-Origin"))
                .contains(ProductionServices.CORS_ORIGIN);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            var registered = getJson(SERVICES.consul(), "/v1/catalog/service/gateway-server");
            assertThat(registered.valueStream().map(node -> node.path("ServiceName").asString()))
                    .contains("gateway-server");
        });
        send(HTTP, request(SERVICES.gateway(), "/accounts/internal/ping"), 403);
        send(HTTP, request(SERVICES.gateway(), "/system/actuator/health"), 403);

        URI wsUri = URI.create("ws://" + SERVICES.gateway().getAuthority() + "/system/ws-stomp");
        assertThatThrownBy(() -> HTTP.newWebSocketBuilder()
                .header("Origin", "https://evil.example.com")
                .buildAsync(wsUri, new WebSocket.Listener() {})
                .get(10, TimeUnit.SECONDS))
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(ex -> {
                    if (ex.getCause() instanceof WebSocketHandshakeException handshakeEx) {
                        assertThat(handshakeEx.getResponse().statusCode()).isEqualTo(403);
                    }
                });
        WebSocket ws = HTTP.newWebSocketBuilder()
                .header("Origin", ProductionServices.CORS_ORIGIN)
                .buildAsync(wsUri, new WebSocket.Listener() {})
                .get(10, TimeUnit.SECONDS);
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "smoke").get(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("内部账号和用户接口按机器令牌及 scope 授权")
    void shouldEnforceMachineClientAndScopeContracts() throws IOException, InterruptedException {
        String toAuth = serviceToken("system-to-auth", "accounts.read", SERVICES.systemToAuthSecret());
        String toSystem = serviceToken("auth-to-system", "authorization.read users.sync", SERVICES.authToSystemSecret());

        send(HTTP, request(SERVICES.auth(), "/internal/accounts/count"), 401);
        send(HTTP, authorized(SERVICES.auth(), "/internal/accounts/count", toSystem), 401);
        send(HTTP, authorized(SERVICES.auth(), "/internal/online-users", toAuth), 403);
        send(HTTP, authorized(SERVICES.auth(), "/internal/accounts/count", toAuth), 200);
        var authAccount = json(send(HTTP,
                authorized(SERVICES.auth(), "/internal/accounts/by-username/admin", toAuth), 200));
        long adminId = authAccount.path("accountId").asLong();
        assertThat(adminId).isPositive();
        var batch = json(send(HTTP, postJson(authorized(SERVICES.auth(), "/internal/accounts/batch", toAuth),
                Map.of("accountIds", List.of(adminId))), 200));
        assertThat(batch.valueStream()).containsExactly(authAccount);

        long accountId = new SecureRandom().nextLong(1, 1L << 52);
        String userPath = "/internal/users/from-account";
        String authorizationPath = "/internal/authorization/" + accountId;
        send(HTTP, postJson(authorized(SERVICES.system(), userPath, toSystem),
                Map.of("accountId", accountId, "username", "smoke-" + accountId)), 204);
        send(HTTP, authorized(SERVICES.system(), authorizationPath, toSystem), 200);
        send(HTTP, authorized(SERVICES.system(), userPath + "/" + accountId, toSystem).DELETE(), 204);
        send(HTTP, authorized(SERVICES.system(), authorizationPath, toSystem), 404);
    }

    @Test
    @DisplayName("文件发布连续失败 8 次后轮询转人工，同一工单只恢复一次并可下载原文")
    void shouldRecoverFileThroughGatewayWhenPublicationRollsBack() throws Exception {
        URI gateway = SERVICES.gateway();
        String uploadPath = "/system/api/files";
        awaitAdminAuthorization();
        String token = userToken(gateway);
        long initialSample = awaitRecoverySample(0, 0);
        String content = "recover this exact file";
        String boundary = "eagle-file-acceptance";
        var multipart = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"acceptance-replay.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\n" + content + "\r\n--" + boundary + "--\r\n";

        long id;
        long exhaustedSample;
        String statusPath;
        try (var connection = SERVICES.systemDatabase(); var sql = connection.createStatement()) {
            sql.execute("ALTER TABLE sys_file ADD CONSTRAINT smoke_block_file_publish "
                    + "CHECK (original_name <> 'acceptance-replay.txt' OR deleted)");
            try {
                var response = send(HTTP, authorized(gateway, uploadPath, token)
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofString(multipart)), 202);
                id = json(response).path("id").asLong();
                URI status = response.uri().resolve(response.headers().firstValue("Location").orElseThrow());
                assertThat(status).isEqualTo(gateway.resolve(uploadPath + "/" + id + "/info"));
                statusPath = status.getPath();
                send(HTTP, authorized(gateway, statusPath, token), 202);
                send(HTTP, authorized(gateway, uploadPath + "/" + id, token), 404);
                // 只推进下一次可认领时间，每次仍由实际调度、MinIO 写入及数据库发布失败消费预算。
                for (int attempt = 1; attempt <= 8; attempt++) {
                    assertThat(sql.executeUpdate("UPDATE sys_pending_file_upload SET retry_at=now() WHERE file_id=" + id))
                            .isOne();
                    int expected = attempt;
                    await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(250)).until(() -> {
                        try (var rows = sql.executeQuery("SELECT recovery_attempts FROM sys_pending_file_upload WHERE file_id=" + id)) {
                            return rows.next() && rows.getInt(1) == expected;
                        }
                    });
                }
                await().atMost(Duration.ofSeconds(15)).until(() -> SERVICES.systemLogs().lines()
                        .filter(line -> line.contains("文件上传重试失败") && line.contains("fileId=" + id)).count() == 8);
                send(HTTP, authorized(gateway, statusPath, token), 202);
                assertThat(sql.executeUpdate("UPDATE sys_pending_file_upload SET retry_at=now() WHERE file_id=" + id))
                        .isOne();
                var terminal = send(HTTP, authorized(gateway, statusPath, token), 409);
                assertThat(json(terminal).path("errorCode").asInt()).isEqualTo(40010);
                assertThat(terminal.headers().firstValue("Retry-After")).isEmpty();
                exhaustedSample = awaitRecoverySample(1, initialSample);
            } finally {
                sql.execute("ALTER TABLE sys_file DROP CONSTRAINT smoke_block_file_publish");
            }
            try (var retry = connection.prepareStatement("""
                    SELECT sys_retry_upload(?, tenant_id, id, 'OPS-FILE') FROM sys_file WHERE id=?
                    """)) {
                retry.setObject(1, UUID.randomUUID());
                retry.setLong(2, id);
                for (boolean accepted : List.of(true, false)) {
                    try (var rows = retry.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getBoolean(1)).isEqualTo(accepted);
                    }
                }
            }
        }
        await().atMost(Duration.ofSeconds(90)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(json(send(HTTP, authorized(gateway, statusPath, token), 200)).path("id").asLong())
                        .isEqualTo(id));
        assertThat(send(HTTP, authorized(gateway, uploadPath + "/" + id, token), 200).body()).isEqualTo(content);
        try (var connection = SERVICES.systemDatabase();
             var done = connection.prepareStatement("SELECT count(*) FROM sys_pending_file_upload WHERE file_id = ?")) {
            done.setLong(1, id);
            try (var rows = done.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isZero();
            }
        }
        long cleared = awaitRecoverySample(0, exhaustedSample);
        System.out.printf("U03 attempts=8 exhausted=0,1,0 samples=%d,%d,%d ticket=true,false download=true pending=0%n",
                initialSample, exhaustedSample, cleared);
    }

    private static long awaitRecoverySample(int expected, long after) {
        // 同次抓取校验时间和积压量，缺指标不能按零处理。
        return await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).until(() -> {
            String body = send(HTTP, request(SERVICES.systemManagement(), "/actuator/prometheus"), 200).body();
            double value = recoveryGauge(body, "eagle_file_recovery_exhausted");
            return value == expected ? (long) recoveryGauge(body, "eagle_file_recovery_last_success_seconds") : 0L;
        }, sample -> sample > after);
    }

    private static double recoveryGauge(String body, String name) {
        var matches = body.lines().filter(line -> line.startsWith(name + "{") || line.startsWith(name + " ")).toList();
        assertThat(matches).as(name).hasSize(1);
        return Double.parseDouble(matches.getFirst().split(" ")[1]);
    }

    @Test
    @DisplayName("经网关完成 PKCE 登录和会话撤销，旧令牌不能继续访问系统接口")
    void shouldRejectRevokedSessionThroughGateway() throws IOException, InterruptedException, NoSuchAlgorithmException {
        URI gateway = SERVICES.gateway();
        String monitorPath = "/system/monitor/online-users";
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> send(HTTP, request(gateway, monitorPath), 401));
        awaitAdminAuthorization();

        String admin = userToken(gateway);
        send(HTTP, authorized(SERVICES.auth(), "/internal/accounts/count", admin), 401);

        String targetToken = userToken(gateway);
        String[] segments = targetToken.split("[.]", 3);
        assertThat(segments.length).as("JWT 段数").isEqualTo(3);
        String target = JSON.readTree(Base64.getUrlDecoder().decode(segments[1])).path("jti").asString();
        assertThat(target).isNotBlank();

        assertThat(onlineTokenIds(targetToken, monitorPath)).contains(target);
        send(HTTP, authorized(gateway, monitorPath + "/" + target, admin).DELETE(), 204);
        send(HTTP, authorized(gateway, monitorPath, targetToken), 401);
        assertThat(onlineTokenIds(admin, monitorPath)).doesNotContain(target);
    }

    @Test
    @DisplayName("账号注册消息首次写库失败后重试成功，重复投递只保留一个用户和默认角色")
    void shouldRetryRegistrationAndKeepOneUserOnRedelivery() throws IOException, InterruptedException, SQLException {
        String eventId = UUID.randomUUID().toString();
        String payload = JSON.writeValueAsString(Map.of(
                "eventId", eventId, "eventType", "AccountRegisteredIntegrationEvent",
                "eventVersion", "1.0", "occurredOn", "2026-11-30T12:00:00",
                "accountId", RETRY_ACCOUNT_ID, "username", "smoke-retry-user"));
        try (var connection = SERVICES.systemDatabase(); var statement = connection.createStatement()) {
            // 序列增量不回滚，只让本用例的第一笔插入返回可重试错误。
            statement.execute("CREATE SEQUENCE smoke_registration_attempts");
            statement.execute("""
                    CREATE FUNCTION smoke_fail_first_registration() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        IF nextval('smoke_registration_attempts') = 1 THEN
                            RAISE EXCEPTION USING ERRCODE = '40001', MESSAGE = 'smoke first insert';
                        END IF;
                        RETURN NEW;
                    END
                    $$
                    """);
            statement.execute("""
                    CREATE TRIGGER smoke_fail_first_registration BEFORE INSERT ON sys_user
                    FOR EACH ROW WHEN (NEW.account_id = %d)
                    EXECUTE FUNCTION smoke_fail_first_registration()
                    """.formatted(RETRY_ACCOUNT_ID));
            try {
                var initialQueue = await().atMost(Duration.ofSeconds(30)).until(
                        ProductionSmokeTest::registrationQueue,
                        queue -> acknowledged(queue) > 0 && queue.path("messages").asLong() == 0);
                long before = acknowledged(initialQueue);
                publishRegistration(eventId, payload);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertRegistrationAcknowledged(before + 1);
                    assertRegistrationResult(statement, eventId);
                });

                publishRegistration(eventId, payload);
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                    assertRegistrationAcknowledged(before + 2);
                    assertRegistrationResult(statement, eventId);
                });
            } finally {
                statement.execute("DROP TRIGGER smoke_fail_first_registration ON sys_user");
                statement.execute("DROP FUNCTION smoke_fail_first_registration()");
                statement.execute("DROP SEQUENCE smoke_registration_attempts");
            }
        }
    }

    private static void assertRegistrationResult(Statement statement, String eventId) throws SQLException {
        try (var rows = statement.executeQuery("""
                SELECT u.username, u.version, m.status, r.role_code, r.tenant_id
                FROM sys_user u
                LEFT JOIN sys_tenant_member m ON m.account_id = u.account_id AND m.tenant_id = '0'
                LEFT JOIN sys_tenant_member_role mr ON mr.member_id = m.id
                LEFT JOIN sys_role r ON r.id = mr.role_id WHERE u.account_id = %d
                """.formatted(RETRY_ACCOUNT_ID))) {
            assertThat(rows.next()).as("注册消息已创建用户").isTrue();
            assertThat(rows.getString("username")).isEqualTo("smoke-retry-user");
            assertThat(rows.getLong("version")).as("重复投递没有更新用户").isZero();
            assertThat(rows.getString("status")).isEqualTo("ACTIVE");
            assertThat(rows.getString("tenant_id")).isEqualTo("0");
            assertThat(rows.getString("role_code")).isEqualTo("user");
            assertThat(rows.next()).as("只有一条用户及默认角色关联").isFalse();
        }
        try (var attempts = statement.executeQuery("SELECT last_value FROM smoke_registration_attempts")) {
            assertThat(attempts.next()).isTrue();
            assertThat(attempts.getLong(1)).as("一次失败和一次成功插入").isEqualTo(2L);
        }
        try (var check = statement.getConnection().prepareStatement("SELECT 1 FROM sys_dead_letter WHERE event_id = ?")) {
            check.setString(1, eventId);
            try (var rows = check.executeQuery()) {
                assertThat(rows.next()).as("重试成功后没有死信记录").isFalse();
            }
        }
    }

    private static JsonNode registrationQueue() throws IOException, InterruptedException {
        return json(send(HTTP, rabbitRequest("/api/queues/%2F/" + REGISTRATION_QUEUE), 200));
    }

    private static long acknowledged(JsonNode queue) {
        return queue.path("message_stats").path("ack").asLong();
    }

    private static void assertRegistrationAcknowledged(long expected) throws IOException, InterruptedException {
        var queue = registrationQueue();
        assertThat(acknowledged(queue)).as("队列累计 ACK").isEqualTo(expected);
        assertThat(queue.path("messages").asLong()).as("待处理与未确认的消息数").isZero();
    }

    @Test
    @DisplayName("注销必达路由缺失时 Outbox 失败，恢复绑定后原事件可重放且清理一次")
    void shouldRecoverDeletionWhenRequiredRouteReturns() throws Exception {
        long account = 900006L;
        String registration = UUID.randomUUID().toString();
        String event = UUID.randomUUID().toString();
        String record = UUID.randomUUID().toString();
        String bindings = "/api/bindings/%2F/e/" + AUTH_EXCHANGE + "/q/" + AUTH_EXCHANGE
                + ".system_account_deleted";
        publishRegistration(registration, JSON.writeValueAsString(Map.of("eventId", registration,
                "accountId", account, "username", "smoke-required-route")));
        try (var system = SERVICES.systemDatabase(); var auth = SERVICES.authDatabase();
             var users = system.prepareStatement("SELECT count(*) FROM sys_user WHERE account_id = ?")) {
            users.setLong(1, account);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertUserCount(users, 1));
            var binding = json(send(HTTP, rabbitRequest(bindings), 200)).valueStream()
                    .filter(row -> "account.deleted".equals(row.path("routing_key").asString())).findFirst().orElseThrow();
            String key = binding.path("properties_key").asString();
            send(HTTP, rabbitRequest(bindings + "/" + key).DELETE(), 204);
            try (var insert = auth.prepareStatement("""
                    INSERT INTO outbox_record (id, status, record_key, record_type, payload, created_at,
                        next_retry_at, failure_count, partition_no, handler_id)
                    VALUES (?, 'NEW', 'account-900006', 'com.eagle.auth.core.domain.event.AccountDeletedEvent',
                        ?, now(), now(), 8, (SELECT min(partition_number) FROM outbox_partition), 'auth.account.deleted')
                    """)) {
                insert.setString(1, record);
                insert.setString(2, JSON.writeValueAsString(Map.of("accountId", account,
                        "identity", Map.of("eventId", event, "occurredOn", "2026-12-16T01:00:00"))));
                assertThat(insert.executeUpdate()).isOne();
                await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(outboxStatus(record)).isEqualTo("FAILED"));
                assertUserCount(users, 1);
            } finally {
                send(HTTP, postJson(rabbitRequest(bindings),
                        Map.of("routing_key", "account.deleted", "arguments", Map.of())), 201);
            }
            UUID operation = UUID.randomUUID();
            assertThat(AccountReplayProbe.replay(auth, operation, record, event)).isTrue();
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                assertThat(outboxStatus(record)).isEqualTo("COMPLETED");
                assertUserCount(users, 0);
            });
            assertThat(AccountReplayProbe.replay(auth, operation, record, event)).isFalse();
        }
    }

    @Test
    @Order(Integer.MAX_VALUE - 1)
    @DisplayName("损坏死信隔离失败后恢复消费，缺字段事件修正并重复投递只生效一次")
    void shouldQuarantineInvalidAccountEventsAndAcceptCorrectedPayloadsWhenReplayed() throws Exception {
        String marker = "private-amqp-" + UUID.randomUUID();
        String registration = UUID.randomUUID().toString();
        String queue = REGISTRATION_QUEUE + ".dlq";
        String digest;
        try (var connection = SERVICES.systemDatabase(); var statement = connection.createStatement()) {
            // 让隔离存储持续不可用，确认只停损坏死信所在队列且没有提前 ACK。
            statement.execute("ALTER TABLE sys_amqp_quarantine RENAME TO smoke_quarantine_unavailable");
            try {
                publishRegistration(registration, marker);
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
                    var stats = json(send(HTTP, rabbitRequest("/api/queues/%2F/" + queue), 200));
                    assertThat(stats.path("consumers").asInt()).isZero();
                    assertThat(stats.path("messages_ready").asInt()).isOne();
                });
                String logs = SERVICES.systemLogs();
                assertThat(logs.contains(marker)).isFalse();
                assertThat(logs.lines().filter(line -> line.contains("死信隔离失败")).count()).isEqualTo(3L);
            } finally {
                statement.execute("ALTER TABLE smoke_quarantine_unavailable RENAME TO sys_amqp_quarantine");
            }
            SERVICES.restartSystem();
            publishRegistration(registration, marker);
            try (var query = connection.prepareStatement("""
                    SELECT count(*) FROM sys_amqp_quarantine
                    WHERE queue_name=? AND payload=convert_to(?, 'UTF8') AND resolved_at IS NULL
                    """)) {
                query.setString(1, queue);
                query.setString(2, marker);
                await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> assertUserCount(query, 1));
            }
            try (var row = statement.executeQuery("SELECT fingerprint FROM sys_amqp_quarantine")) {
                assertThat(row.next()).isTrue();
                digest = row.getString(1);
                assertThat(row.next()).isFalse();
            }
        }
        long account = 900005L;
        String deletion = UUID.randomUUID().toString();
        publishRegistration(registration, JSON.writeValueAsString(Map.of("eventId", registration, "accountId", account)));
        publishAccountEvent("account.deleted", deletion, JSON.writeValueAsString(Map.of("eventId", deletion)));
        try (var connection = SERVICES.systemDatabase();
             var deadLetters = connection.prepareStatement("""
                     SELECT tag, status, total_attempts FROM sys_dead_letter
                     WHERE event_id IN (?, ?) ORDER BY tag
                     """);
             var users = connection.prepareStatement("SELECT count(*) FROM sys_user WHERE account_id = ?")) {
            deadLetters.setString(1, registration);
            deadLetters.setString(2, deletion);
            users.setLong(1, account);
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                try (var rows = deadLetters.executeQuery()) {
                    for (String tag : List.of("account.deleted", "account.registered")) {
                        assertThat(rows.next()).as("待处理死信 %s", tag).isTrue();
                        assertThat(rows.getString("tag")).isEqualTo(tag);
                        assertThat(rows.getString("status")).isEqualTo("PENDING");
                        assertThat(rows.getInt("total_attempts")).isEqualTo(4);
                    }
                    assertThat(rows.next()).isFalse();
                }
            });
            assertUserCount(users, 0);
            String corrected = JSON.writeValueAsString(Map.of(
                    "eventId", registration, "accountId", account, "username", "smoke-corrected-user"));
            publishRegistration(registration, corrected);
            publishRegistration(registration, corrected);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertUserCount(users, 1));
            try (var resolve = connection.prepareStatement("SELECT sys_resolve_account_quarantine(?, ?, ?)")) {
                resolve.setString(1, digest);
                resolve.setObject(2, UUID.fromString(registration));
                boolean resolved = false;
                for (long target : new long[]{99999999L, account, account}) {
                    resolve.setLong(3, target);
                    try (var row = resolve.executeQuery()) {
                        assertThat(row.next()).isTrue();
                        assertThat(row.getBoolean(1)).isEqualTo(target == account && !resolved);
                    }
                    resolved |= target == account;
                }
            }
            publishAccountEvent("account.deleted", deletion, JSON.writeValueAsString(Map.of(
                    "eventId", deletion, "accountId", account)));
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertUserCount(users, 0));
            assertThat(SERVICES.systemLogs().contains(marker)).isFalse();
        }
    }

    private static void assertUserCount(PreparedStatement users, int count) throws SQLException {
        try (var row = users.executeQuery()) {
            assertThat(row.next()).isTrue();
            assertThat(row.getInt(1)).isEqualTo(count);
        }
    }

    private static void publishRegistration(String eventId, String payload) throws IOException, InterruptedException {
        publishAccountEvent("account.registered", eventId, payload);
    }

    private static void publishAccountEvent(String routingKey, String eventId, String payload)
            throws IOException, InterruptedException {
        var publish = postJson(rabbitRequest("/api/exchanges/%2F/" + AUTH_EXCHANGE + "/publish"), Map.of(
                "properties", Map.of("content_type", "application/json", "message_id", eventId),
                "routing_key", routingKey, "payload", payload, "payload_encoding", "string"));
        assertThat(json(send(HTTP, publish, 200)).path("routed").asBoolean()).isTrue();
    }

    private static HttpRequest.Builder rabbitRequest(String path) {
        // 管理端口首个请求可能是带消息体的 POST，避免 h2c 升级中断导致投递结果不明。
        return request(SERVICES.rabbitManagement(), path)
                .version(HttpClient.Version.HTTP_1_1)
                .header("Authorization", SERVICES.rabbitManagementAuthorization());
    }

    @Test
    @DisplayName("Redis 拒绝写入时强退明确失败，恢复后同一会话可重试撤销")
    void shouldAllowRetryWhenRedisRejectsRevocation() throws Exception {
        awaitAdminAuthorization();
        String target = userToken(SERVICES.gateway());
        var claims = JSON.readTree(Base64.getUrlDecoder().decode(target.split("[.]")[1]));
        String jti = claims.path("jti").asString();
        String machine = serviceToken("system-to-auth", "sessions.revoke", SERVICES.systemToAuthSecret());
        long actor = claims.path("id").asLong();
        assertThat(actor).isPositive();
        String requestId = UUID.randomUUID().toString();
        String path = "/internal/online-users/" + jti + "?actorId=" + actor + "&requestId=" + requestId;
        String monitor = "/system/monitor/online-users";
        assertThat(onlineTokenIds(target, monitor)).contains(jti);
        try {
            SERVICES.setRedisWriteLimit(true);
            var failure = send(HTTP, authorized(SERVICES.auth(), path, machine).DELETE(), 500);
            assertThat(json(failure).path("errorCode").asInt()).isEqualTo(503);
        } finally {
            SERVICES.setRedisWriteLimit(false);
        }
        try (var db = SERVICES.authDatabase(); var sql = db.prepareStatement(
                "SELECT count(*) FROM auth_change_history WHERE request_id=? AND action='STAFF_REVOKE'")) {
            sql.setString(1, requestId);
            try (var row = sql.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getLong(1)).isZero();
            }
        }
        assertThat(onlineTokenIds(target, monitor)).contains(jti);
        String admin = userToken(SERVICES.gateway());
        send(HTTP, authorized(SERVICES.gateway(), monitor + "/" + jti, admin).DELETE(), 204);
        send(HTTP, authorized(SERVICES.gateway(), monitor, target), 401);
    }

    @Test
    @Order(Integer.MAX_VALUE)
    @DisplayName("两组三服务跨实例登录、短信、文件和撤销一致，撤掉一组后仍可服务")
    void shouldContinueServingWhenOneReplicaGroupStops() throws Exception {
        awaitAdminAuthorization();
        SERVICES.startPeers();
        String token;
        String download;
        try {
            awaitPassingInstances(2);
            token = userToken(SERVICES.auth(), SERVICES.authPeer());
            send(HTTP, authorized(SERVICES.gatewayPeer(), "/system/users/me", token), 200);
            verifySmsAcrossInstances();
            String boundary = "eagle-peer-file";
            String multipart = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                    + "filename=\"shared.txt\"\r\nContent-Type: text/plain\r\n\r\nshared-content\r\n--" + boundary + "--\r\n";
            var uploaded = send(HTTP, authorized(SERVICES.systemPeer(), "/api/files", token)
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofString(multipart)), 201);
            download = "/api/files/" + json(uploaded).path("id").asLong();
            assertThat(send(HTTP, authorized(SERVICES.system(), download, token), 200).body()).isEqualTo("shared-content");

            String target = userToken(SERVICES.gateway());
            String jti = JSON.readTree(Base64.getUrlDecoder().decode(target.split("\\.")[1])).path("jti").asString();
            String monitor = "/monitor/online-users";
            send(HTTP, authorized(SERVICES.systemPeer(), monitor + "/" + jti, token).DELETE(), 204);
            send(HTTP, authorized(SERVICES.system(), monitor, target), 401);
        } finally {
            SERVICES.stopPeers();
        }
        awaitPassingInstances(1);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(send(HTTP, authorized(SERVICES.gateway(), "/system" + download, token), 200).body())
                        .isEqualTo("shared-content"));
        assertThat(userToken(SERVICES.gateway())).isNotBlank();
    }

    private static void awaitPassingInstances(int count) {
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
            for (String service : List.of("auth", "system", "gateway-server")) {
                var instances = getJson(SERVICES.consul(), "/v1/health/service/" + service + "?passing=true");
                assertThat(instances.size()).as("%s 的健康实例数", service).isEqualTo(count);
                assertThat(instances.valueStream().map(node -> node.path("Service").path("Address").asString()))
                        .as("%s 的健康注册地址", service).doesNotContain("").doesNotHaveDuplicates();
            }
        });
    }

    private static void verifySmsAcrossInstances() throws Exception {
        String number = "13800138000";
        var phone = Map.of("phone", number);
        send(HTTP, postForm(request(SERVICES.auth(), "/sms/code"), phone), 200);
        String code = getJson(SERVICES.sms(), "/").path("code").asString();
        assertThat(code).matches("[0-9]{6}");
        var limited = send(HTTP, postForm(request(SERVICES.authPeer(), "/sms/code"), phone), 500);
        assertThat(json(limited).path("errorCode").asInt()).isEqualTo(11012);
        var form = Map.of("phone", number, "code", code);
        URI accepted = redirect(HTTP, postForm(request(SERVICES.authPeer(), "/login/sms"), form));
        assertThat(accepted.getPath()).isEqualTo("/");
        URI repeated = redirect(HTTP, postForm(request(SERVICES.auth(), "/login/sms"), form));
        assertThat(repeated.getQuery()).isEqualTo("error&sms");
    }

    private static List<String> onlineTokenIds(String admin, String path) throws IOException, InterruptedException {
        return json(send(HTTP, authorized(SERVICES.gateway(), path, admin), 200))
                .path("users").valueStream().map(user -> user.path("tokenId").asString()).toList();
    }

    private static void awaitAdminAuthorization() throws IOException, InterruptedException {
        String toAuth = serviceToken("system-to-auth", "accounts.read", SERVICES.systemToAuthSecret());
        var admin = json(send(HTTP, authorized(SERVICES.auth(), "/internal/accounts/by-username/admin", toAuth), 200));
        long adminId = admin.path("accountId").asLong();
        assertThat(adminId).isPositive();
        String toSystem = serviceToken("auth-to-system", "authorization.read", SERVICES.authToSystemSecret());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var authorization = json(send(HTTP, authorized(SERVICES.system(), "/internal/authorization/" + adminId,
                    toSystem), 200));
            assertThat(authorization.path("roleCodes").valueStream().map(JsonNode::asString)).contains("admin");
        });
    }

    private static String serviceToken(String clientId, String scope, String secret)
            throws IOException, InterruptedException {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        var token = postForm(request(SERVICES.auth(), "/oauth2/token").header("Authorization", "Basic " + basic),
                Map.of("grant_type", "client_credentials", "scope", scope));
        return accessToken(send(HTTP, token, 200));
    }

    private static String userToken(URI gateway) throws IOException, InterruptedException, NoSuchAlgorithmException {
        return userToken(gateway, gateway);
    }

    private static String userToken(URI gateway, URI loginNode)
            throws IOException, InterruptedException, NoSuchAlgorithmException {
        byte[] random = new byte[48];
        new SecureRandom().nextBytes(random);
        var base64url = Base64.getUrlEncoder().withoutPadding();
        String verifier = base64url.encodeToString(random);
        String challenge = base64url.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.UTF_8)));
        String state = UUID.randomUUID().toString();
        String authorize = "/oauth2/authorize?" + encodeForm(Map.of(
                "response_type", "code", "client_id", "eagleWeb", "redirect_uri", REDIRECT_URI,
                "scope", "openid profile", "code_challenge", challenge, "code_challenge_method", "S256",
                "state", state));

        // 每次登录用独立 Cookie 存储，确保撤销的是另一个会话。
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build()) {
            URI loginRedirect = redirect(client, request(gateway, authorize).header("Accept", "text/html"));
            assertThat(loginRedirect).isEqualTo(gateway.resolve("/login"));
            send(client, request(loginNode, "/login"), 200);
            var login = postForm(request(loginNode, "/login"),
                    Map.of("username", ProductionServices.ADMIN_USERNAME, "password", SERVICES.adminPassword()));
            URI resumed = redirect(client, login);
            assertThat(resumed.getScheme()).isEqualTo(gateway.getScheme());
            assertThat(resumed.getAuthority()).isEqualTo(gateway.getAuthority());
            assertThat(resumed.getPath()).isEqualTo("/oauth2/authorize");

            String firstCode = authorizationCode(redirect(client, request(gateway, resumed.toString())), state);
            var badExchange = tokenExchange(gateway, firstCode, "x".repeat(43));
            assertThat(json(send(client, badExchange, 400)).path("error").asString()).isEqualTo("invalid_grant");

            String code = authorizationCode(redirect(client, request(gateway, authorize)), state);
            return accessToken(send(client, tokenExchange(gateway, code, verifier), 200));
        }
    }

    private static String authorizationCode(URI callback, String state) {
        assertThat(callback.getScheme() + "://" + callback.getRawAuthority() + callback.getRawPath())
                .isEqualTo(REDIRECT_URI);
        String query = callback.getRawQuery();
        if (query == null) {
            throw new AssertionError("重定向缺少查询参数");
        }
        var parameters = Arrays.asList(query.split("&"));
        assertThat(parameters).contains("state=" + state);
        return parameters.stream()
                .filter(parameter -> parameter.startsWith("code="))
                .map(parameter -> URLDecoder.decode(parameter.substring("code=".length()), StandardCharsets.UTF_8))
                .findFirst().orElseThrow(() -> new AssertionError("管理员登录未返回授权码"));
    }

    private static HttpRequest.Builder tokenExchange(URI gateway, String code, String verifier) {
        return postForm(request(gateway, "/oauth2/token"), Map.of(
                "grant_type", "authorization_code", "code", code, "code_verifier", verifier,
                "client_id", "eagleWeb", "redirect_uri", REDIRECT_URI));
    }

    private static URI redirect(HttpClient client, HttpRequest.Builder builder) throws IOException, InterruptedException {
        var request = builder.build();
        var response = CandidateDiagnostics.send(client, request, HttpResponse.BodyHandlers.discarding());
        assertThat(response.statusCode()).as("%s %s 重定向", request.method(), request.uri().getPath()).isIn(302, 303);
        return request.uri().resolve(response.headers().firstValue("Location").orElseThrow());
    }

    private static HttpRequest.Builder request(URI service, String path) {
        return HttpRequest.newBuilder(service.resolve(path)).timeout(Duration.ofSeconds(10));
    }

    private static HttpRequest.Builder authorized(URI service, String path, String token) {
        return request(service, path).header("Authorization", "Bearer " + token);
    }

    private static HttpRequest.Builder postForm(HttpRequest.Builder request, Map<String, String> form) {
        return request.header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(encodeForm(form)));
    }

    private static String encodeForm(Map<String, String> form) {
        return form.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static HttpRequest.Builder postJson(HttpRequest.Builder request, Map<String, ?> body) {
        return request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder builder, int expectedStatus)
            throws IOException, InterruptedException {
        HttpRequest request = builder.build();
        var response = CandidateDiagnostics.send(client, request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", request.method(), request.uri().getPath())
                .isEqualTo(expectedStatus);
        return response;
    }

    private static JsonNode getJson(URI service, String path) throws IOException, InterruptedException {
        return json(send(HTTP, request(service, path), 200));
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    private static String accessToken(HttpResponse<String> response) {
        String token = json(response).path("access_token").asString();
        assertThat(token.isBlank()).as("OAuth2 响应包含 access_token").isFalse();
        return token;
    }
}
