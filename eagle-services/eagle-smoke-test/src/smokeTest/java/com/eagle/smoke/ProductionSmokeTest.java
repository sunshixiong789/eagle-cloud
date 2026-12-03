package com.eagle.smoke;

import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
class ProductionSmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REDIRECT_URI = "http://localhost:8080/auth/oauth2/callback";
    private static final String AUTH_EXCHANGE = "prod_eagle_auth_events";
    private static final String REGISTRATION_QUEUE = AUTH_EXCHANGE + ".system_account_registered";
    private static final long RETRY_ACCOUNT_ID = 900001L;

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
    @DisplayName("三服务健康和就绪，Auth 发布 OIDC 元数据，两个业务服务使用虚拟线程")
    void shouldExposeHealthAndProductionRuntime() throws IOException, InterruptedException {
        for (URI service : List.of(SERVICES.auth(), SERVICES.system(), SERVICES.gateway())) {
            assertThat(getJson(service, "/actuator/health").path("status").asString()).isEqualTo("UP");
            assertThat(getJson(service, "/actuator/health/readiness").path("status").asString()).isEqualTo("UP");
        }
        assertThat(getJson(SERVICES.auth(), "/.well-known/openid-configuration").path("issuer").asString())
                .isEqualTo(ProductionServices.AUTH_ISSUER);
        assertThat(SERVICES.authLogs()).contains("异步执行器初始化完成(虚拟线程)");
        assertThat(SERVICES.systemLogs()).contains("异步执行器初始化完成(虚拟线程)");
        assertThat(SERVICES.gatewayLogs()).doesNotContain("LoadBalancerCaffeineWarnLogger");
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
    @DisplayName("Gateway 使用 Consul 的 CORS 配置并注册服务，拒绝内部路径并校验 WebSocket 跨域")
    void shouldUseConsulAndBlockInternalRoutes() throws Exception {
        var preflight = request(SERVICES.gateway(), "/actuator/health")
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
                SELECT u.username, u.version, r.role_code
                FROM sys_user u LEFT JOIN sys_user_role ur ON ur.user_id = u.id
                LEFT JOIN sys_role r ON r.id = ur.role_id WHERE u.account_id = %d
                """.formatted(RETRY_ACCOUNT_ID))) {
            assertThat(rows.next()).as("注册消息已创建用户").isTrue();
            assertThat(rows.getString("username")).isEqualTo("smoke-retry-user");
            assertThat(rows.getLong("version")).as("重复投递没有更新用户").isZero();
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

    private static void publishRegistration(String eventId, String payload) throws IOException, InterruptedException {
        var publish = postJson(rabbitRequest("/api/exchanges/%2F/" + AUTH_EXCHANGE + "/publish"), Map.of(
                "properties", Map.of("content_type", "application/json", "message_id", eventId),
                "routing_key", "account.registered", "payload", payload, "payload_encoding", "string"));
        assertThat(json(send(HTTP, publish, 200)).path("routed").asBoolean()).isTrue();
    }

    private static HttpRequest.Builder rabbitRequest(String path) {
        return request(SERVICES.rabbitManagement(), path)
                .header("Authorization", SERVICES.rabbitManagementAuthorization());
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
            send(client, request(gateway, "/login"), 200);
            var login = postForm(request(gateway, "/login"),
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
        var response = client.send(request, HttpResponse.BodyHandlers.discarding());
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
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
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
