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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@DisplayName("生产配置下的跨服务冒烟测试")
class ProductionSmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REDIRECT_URI = "http://localhost:8080/auth/oauth2/callback";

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
    @DisplayName("Gateway 使用 Consul 的 CORS 配置并注册服务，拒绝内部路径")
    void shouldUseConsulAndBlockInternalRoutes() throws IOException, InterruptedException {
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
    @DisplayName("管理员通过 PKCE 登录，跨服务查询并撤销另一会话")
    void shouldRevokeAnotherAdminSessionThroughSystem() throws IOException, InterruptedException, NoSuchAlgorithmException {
        String admin = userToken();
        send(HTTP, authorized(SERVICES.auth(), "/internal/accounts/count", admin), 401);

        String[] segments = userToken().split("[.]", 3);
        assertThat(segments.length).as("JWT 段数").isEqualTo(3);
        String target = JSON.readTree(Base64.getUrlDecoder().decode(segments[1])).path("jti").asString();
        assertThat(target).isNotBlank();

        String monitorPath = "/monitor/online-users";
        assertThat(onlineTokenIds(admin, monitorPath)).contains(target);
        send(HTTP, authorized(SERVICES.system(), monitorPath + "/" + target, admin).DELETE(), 204);
        assertThat(onlineTokenIds(admin, monitorPath)).doesNotContain(target);
    }

    private static List<String> onlineTokenIds(String admin, String path) throws IOException, InterruptedException {
        return json(send(HTTP, authorized(SERVICES.system(), path, admin), 200))
                .path("users").valueStream().map(user -> user.path("tokenId").asString()).toList();
    }

    private static String serviceToken(String clientId, String scope, String secret)
            throws IOException, InterruptedException {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        var token = postForm(request(SERVICES.auth(), "/oauth2/token").header("Authorization", "Basic " + basic),
                Map.of("grant_type", "client_credentials", "scope", scope));
        return accessToken(send(HTTP, token, 200));
    }

    private static String userToken() throws IOException, InterruptedException, NoSuchAlgorithmException {
        byte[] random = new byte[48];
        new SecureRandom().nextBytes(random);
        var base64url = Base64.getUrlEncoder().withoutPadding();
        String verifier = base64url.encodeToString(random);
        String challenge = base64url.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.UTF_8)));
        String authorize = "/oauth2/authorize?" + encodeForm(Map.of(
                "response_type", "code", "client_id", "eagleWeb", "redirect_uri", REDIRECT_URI,
                "scope", "openid profile", "code_challenge", challenge, "code_challenge_method", "S256"));

        // 每次登录用独立 Cookie 存储，确保撤销的是另一个会话。
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build()) {
            send(client, postForm(request(SERVICES.auth(), "/login"),
                    Map.of("username", ProductionServices.ADMIN_USERNAME, "password", SERVICES.adminPassword())), 302);
            var location = send(client, request(SERVICES.auth(), authorize), 302).headers().firstValue("Location");
            assertThat(location.isPresent()).as("授权响应包含重定向").isTrue();
            String query = URI.create(location.orElseThrow()).getRawQuery();
            if (query == null) {
                throw new AssertionError("重定向缺少查询参数");
            }
            String code = Arrays.stream(query.split("&"))
                    .filter(parameter -> parameter.startsWith("code="))
                    .map(parameter -> URLDecoder.decode(parameter.substring("code=".length()), StandardCharsets.UTF_8))
                    .findFirst().orElseThrow(() -> new AssertionError("管理员登录未返回授权码"));
            var token = postForm(request(SERVICES.auth(), "/oauth2/token"), Map.of(
                    "grant_type", "authorization_code", "code", code, "code_verifier", verifier,
                    "client_id", "eagleWeb", "redirect_uri", REDIRECT_URI));
            return accessToken(send(client, token, 200));
        }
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
