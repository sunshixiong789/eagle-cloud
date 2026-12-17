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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@DisplayName("开启多租户开关后的真实容器端到端冒烟测试")
class MultiTenancySmokeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REDIRECT_URI = "http://localhost:8080/auth/oauth2/callback";

    @AutoClose
    private static final TenantSmokeEnvironment SERVICES = System.getProperty("eagle.smoke.monolithJar") == null
            ? new ProductionServices(true) : new MonolithServices();

    @AutoClose
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeAll
    static void startServices(@TempDir Path workDir) throws IOException, InterruptedException {
        SERVICES.start(workDir);
    }

    @Test
    @DisplayName("账号事件缺字段时保留失败记录，按原始账号纠正后重投并留痕")
    void shouldAuditReplayWhenAccountEventIsIncomplete() throws Exception {
        AccountReplayProbe.run(SERVICES);
    }

    @Test
    @DisplayName("多租户全链路：租户创建、成员授权、tenant_switch、PostgreSQL @TenantId 隔离、共享字典、防伪造与 WebSocket 订阅隔离")
    void shouldEnforceEndToEndMultiTenancyAcrossContainers()
            throws Exception {
        URI gateway = SERVICES.gateway();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                send(HTTP, request(gateway, "/system/api/tenants"), 401));
        awaitAdminAuthorization();

        // 1. 平台超管登录，JWT 自动携带 defaultTenantId="0" 与 ROLE_super_admin
        String adminToken = loginPkce(gateway, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
        JsonNode adminClaims = jwtPayload(adminToken);
        assertThat(adminClaims.path("tenant_id").asString()).isEqualTo("0");
        assertThat(adminClaims.path("roles").valueStream().map(JsonNode::asString))
                .contains("super_admin", "admin");

        // 2. 创建两个独立租户 t-alpha 与 t-beta，以及平台全局共享字典
        String tenantAlpha = "t-alpha";
        String tenantBeta = "t-beta";
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", adminToken),
                Map.of("tenantId", tenantAlpha, "name", "Alpha租户")), 201);
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", adminToken),
                Map.of("tenantId", tenantBeta, "name", "Beta租户", "maxMembers", 1)), 201);
        send(HTTP, postJson(authorized(gateway, "/system/dicts", adminToken),
                Map.of("dictType", "NOTICE_TYPE", "dictName", "全局烟测字典",
                        "description", "跨租户共享字典", "remarks", "smoke")), 201);

        // 验证系统自动为 t-beta 预置隔离角色，且在真实 PostgreSQL 中带有对应 tenant_id 列
        Long alphaAdminRoleId = findTenantRoleId(gateway, adminToken, tenantAlpha, "admin");
        Long betaUserRoleId = findTenantRoleId(gateway, adminToken, tenantBeta, "user");
        send(HTTP, postJson(authorized(gateway, "/system/roles", adminToken)
                        .header("X-Tenant-Id", tenantBeta),
                Map.of("roleName", "Beta编辑", "roleCode", "beta_editor",
                        "roleDesc", "仅Beta可见角色", "sortOrder", 10)), 201);

        // 3. 自助注册全局账号 alice，等待 Outbox->MQ 在 system-service 落库后加入双租户
        String aliceUsername = "alice-mt";
        String alicePassword = "Password#12345";
        String requestId = UUID.randomUUID().toString();
        var registerResp = send(HTTP, postJson(request(gateway, "/accounts/register").header("X-Request-Id", requestId),
                Map.of("username", aliceUsername,
                        "password", alicePassword,
                        "phone", "13911112222",
                        "email", "alice-mt@example.com",
                        "nickname", "Alice")), 201);
        long aliceAccountId = json(registerResp).path("accountId").asLong();
        assertThat(aliceAccountId).isPositive();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            try (var conn = SERVICES.systemDatabase();
                 var ps = conn.prepareStatement("SELECT id FROM sys_user WHERE account_id = ?")) {
                ps.setLong(1, aliceAccountId);
                try (var rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                }
            }
        });

        // 分别将 alice 加入 t-alpha（admin）与 t-beta（user）
        send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                        .header("X-Tenant-Id", tenantAlpha),
                Map.of("accountId", aliceAccountId, "roleIds", List.of(alphaAdminRoleId), "owner", true)), 201);
        send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                        .header("X-Tenant-Id", tenantBeta),
                Map.of("accountId", aliceAccountId, "roleIds", List.of(betaUserRoleId), "owner", false)), 201);

        // 4. alice PKCE 登录并通过 tenant_switch 切换到 t-alpha / t-beta
        String aliceInitialToken = loginPkce(gateway, aliceUsername, alicePassword);
        var myTenants = json(send(HTTP, authorized(gateway, "/system/api/tenants/mine", aliceInitialToken), 200));
        assertThat(myTenants.valueStream().map(node -> node.path("tenantId").asString()))
                .contains(tenantAlpha, tenantBeta);

        var alphaGrant = switchTenant(gateway, aliceInitialToken, tenantAlpha);
        String aliceAlphaToken = accessToken(alphaGrant);
        JsonNode alphaClaims = jwtPayload(aliceAlphaToken);
        assertThat(alphaClaims.path("tenant_id").asString()).isEqualTo(tenantAlpha);
        assertThat(alphaClaims.path("roles").valueStream().map(JsonNode::asString)).contains("admin");

        // 4.1 真实 PostgreSQL @TenantId 隔离：t-alpha 看不到 t-beta 的专属角色 beta_editor，但能读取全局共享字典
        var alphaRoles = json(send(HTTP, authorized(gateway, "/system/roles?size=50", aliceAlphaToken), 200));
        assertThat(alphaRoles.path("content").valueStream().map(n -> n.path("roleCode").asString()))
                .contains("admin", "user")
                .doesNotContain("beta_editor", "super_admin");
        var globalDict = json(send(HTTP, authorized(gateway, "/system/dicts/type/NOTICE_TYPE", aliceAlphaToken), 200));
        assertThat(globalDict.path("dictType").asString()).isEqualTo("NOTICE_TYPE");

        // 4.2 安全边界与防伪造：租户 ROLE_admin 不可调平台接口（403），伪造 X-Tenant-Id 必须被拦截（403）
        send(HTTP, postJson(authorized(gateway, "/system/dicts", aliceAlphaToken),
                Map.of("dictType", "OPERATION_TYPE", "dictName", "非法写入", "description", "", "remarks", "")), 403);
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", aliceAlphaToken),
                Map.of("tenantId", "t-rogue", "name", "越权租户")), 403);
        send(HTTP, authorized(gateway, "/system/roles", aliceAlphaToken).header("X-Tenant-Id", tenantBeta), 403);

        // 4.3 切换至 t-beta：角色变为仅 user，且可见 t-beta 下的 beta_editor 与同一份共享字典
        var betaGrant = switchTenant(gateway, aliceAlphaToken, tenantBeta);
        String aliceBetaToken = accessToken(betaGrant);
        JsonNode betaClaims = jwtPayload(aliceBetaToken);
        assertThat(betaClaims.path("tenant_id").asString()).isEqualTo(tenantBeta);
        assertThat(betaClaims.path("roles").valueStream().map(JsonNode::asString))
                .containsExactly("user");
        var betaRoles = json(send(HTTP, authorized(gateway, "/system/roles?size=50", aliceBetaToken), 200));
        assertThat(betaRoles.path("content").valueStream().map(n -> n.path("roleCode").asString()))
                .contains("user", "beta_editor");
        send(HTTP, authorized(gateway, "/system/dicts/type/NOTICE_TYPE", aliceBetaToken), 200);
        long warming = System.nanoTime();
        verifySharedDictionary(gateway, adminToken, List.of(aliceAlphaToken, aliceBetaToken));
        verifyAnnouncementPrecision(gateway, tenantAlpha, aliceAccountId, aliceAlphaToken, aliceBetaToken);
        String mailbox = "blacklist-" + UUID.randomUUID() + "@example.invalid";
        String phone = "13988372961";
        for (var item : Map.of("EMAIL", mailbox, "PHONE", phone).entrySet()) {
            var added = send(HTTP, postJson(authorized(gateway, "/auth/admin/blacklist", adminToken),
                    Map.of("type", item.getKey(), "value", item.getValue(), "reason", "privacy-check")), 201);
            long id = json(added).path("id").asLong();
            send(HTTP, authorized(gateway, "/auth/admin/blacklist/" + id, adminToken).DELETE(), 204);
        }
        if (TenantSmokeEnvironment.reliability()) {
            ReliabilityProbe.verifyCache(SERVICES, HTTP, adminToken, aliceAlphaToken, warming);
        }

        // 4.4 数据库物理列校验：sys_role 在真实 PostgreSQL 中按 tenant_id 隔离写入
        try (var conn = SERVICES.systemDatabase();
             var ps = conn.prepareStatement("SELECT tenant_id FROM sys_role WHERE role_code = 'beta_editor'")) {
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("tenant_id")).isEqualTo(tenantBeta);
                assertThat(rs.next()).isFalse();
            }
        }

        // 5. STOMP WebSocket 真实通道验证：t-alpha 令牌允许连接，但跨租户订阅 /topic/tenants/t-beta/... 被 STOMP ERROR 拒绝
        verifyStompTenantSubscriptionIsolation(gateway, aliceAlphaToken, tenantAlpha, tenantBeta);
        long fileId = verifyFileRoundTrip(gateway, aliceAlphaToken);
        verifyPlatformContracts(gateway, adminToken, aliceAlphaToken, aliceBetaToken, fileId);

        // 预先验证每个目标实例与刷新客户端，防止把路由或客户端认证失败误判成撤权成功。
        List<URI> systems;
        URI refreshEndpoint;
        if (SERVICES instanceof ProductionServices cluster) {
            cluster.startPeers();
            systems = List.of(cluster.system(), cluster.systemPeer());
            refreshEndpoint = cluster.authPeer();
        } else if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
            refreshEndpoint = mono.startPeer();
            systems = List.of(gateway, refreshEndpoint);
        } else {
            systems = List.of(gateway);
            refreshEndpoint = gateway;
        }
        if (TenantSmokeEnvironment.reliability()) {
            long candidate = registerAndAwaitUser(gateway, "quota-pressure", "13922229993", "p1@example.com");
            ReliabilityProbe.verify(SERVICES, adminToken, aliceAlphaToken, candidate, betaUserRoleId,
                    requestId, aliceAccountId, systems, refreshEndpoint);
        }
        String roles = "/roles?size=5";
        String members = "/api/tenant/members";
        for (URI system : systems) {
            send(HTTP, authorized(system, roles, aliceBetaToken), 200);
            send(HTTP, authorized(system, members, aliceAlphaToken), 200);
        }
        for (String operation : List.of("logout", "force")) {
            var grant = switchTenant(gateway, aliceAlphaToken, tenantBeta);
            String original = accessToken(grant);
            for (URI system : systems) {
                send(HTTP, authorized(system, roles, original), 200);
            }
            if ("logout".equals(operation)) {
                send(HTTP, postForm(request(gateway, "/oauth2/revoke"), Map.of("client_id", "eagleWeb",
                        "token_type_hint", "refresh_token", "token", json(grant).path("refresh_token").asString())), 200);
            } else {
                String jti = jwtPayload(original).path("jti").asString();
                send(HTTP, authorized(gateway, "/system/monitor/online-users/" + jti, adminToken).DELETE(), 204);
            }
            assertRevoked(systems, operation, roles, original);
            refresh(refreshEndpoint, grant, 400);
            send(HTTP, authorized(gateway, "/system/api/tenant/members", aliceAlphaToken), 200);
        }
        var control = switchTenant(gateway, aliceAlphaToken, tenantBeta);
        var refreshed = refresh(refreshEndpoint, control, 200);
        assertThat(jwtPayload(accessToken(refreshed)).path("tenant_id").asString()).isEqualTo(tenantBeta);

        // 6. 停用 t-beta 后禁止继续向 t-beta 执行 tenant_switch
        send(HTTP, authorized(gateway, "/system/api/tenants/" + tenantBeta + "/suspend", adminToken)
                .POST(HttpRequest.BodyPublishers.noBody()), 204);
        assertRevoked(systems, "suspend", roles, aliceBetaToken);
        verifyStompRejected(gateway, aliceBetaToken);
        refresh(refreshEndpoint, betaGrant, 401);
        var suspendedSwitch = postForm(request(gateway, "/oauth2/token"), Map.of(
                "grant_type", "tenant_switch",
                "client_id", "eagleWeb",
                "subject_token", aliceAlphaToken,
                "tenant_id", tenantBeta));
        HttpResponse<String> deniedResp = HTTP.send(suspendedSwitch.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(deniedResp.statusCode()).isBetween(400, 499);

        // 保留已签发的令牌，逐个验证停租、移除成员和撤回管理员角色。
        send(HTTP, authorized(gateway, "/system/roles?size=5", aliceBetaToken), 401);
        for (URI system : systems) {
            send(HTTP, authorized(system, members, aliceAlphaToken), 200);
        }
        send(HTTP, authorized(gateway, "/system/api/tenant/members", aliceAlphaToken), 200);
        send(HTTP, authorized(gateway, "/system/api/tenants/" + tenantBeta + "/activate", adminToken)
                .POST(HttpRequest.BodyPublishers.noBody()), 204);
        var ordinary = switchTenant(gateway, aliceAlphaToken, tenantBeta);
        String assignment = "/system/api/tenant/members/" + aliceAccountId + "/roles";
        Long editor = findTenantRoleId(gateway, adminToken, tenantBeta, "beta_editor");
        send(HTTP, putJson(authorized(gateway, assignment, adminToken).header("X-Tenant-Id", tenantBeta),
                Map.of("roleIds", List.of(editor), "owner", false)), 200);
        assertRevoked(systems, "ordinary", roles, accessToken(ordinary));
        String editorToken = accessToken(refresh(refreshEndpoint, ordinary, 200));
        assertThat(jwtPayload(editorToken).path("roles").valueStream().map(JsonNode::asString))
                .containsExactly("beta_editor");
        verifyDataScope(gateway, adminToken, editorToken, tenantBeta, editor, aliceAccountId, fileId);
        send(HTTP, authorized(gateway, "/system/api/tenant/members", aliceAlphaToken), 200);
        var renewedGrant = switchTenant(gateway, aliceAlphaToken, tenantBeta);
        String renewedBeta = accessToken(renewedGrant);
        for (URI system : systems) {
            send(HTTP, authorized(system, roles, renewedBeta), 200);
        }
        send(HTTP, authorized(gateway, "/system/roles?size=5", renewedBeta), 200);
        send(HTTP, authorized(gateway, "/system/api/tenant/members/" + aliceAccountId, adminToken)
                .header("X-Tenant-Id", tenantBeta).DELETE(), 204);
        assertRevoked(systems, "remove", roles, renewedBeta);
        refresh(refreshEndpoint, renewedGrant, 401);
        send(HTTP, authorized(gateway, "/system/roles?size=5", renewedBeta), 401);
        send(HTTP, authorized(gateway, "/system/api/tenant/members", aliceAlphaToken), 200);

        Long alphaUserRoleId = findTenantRoleId(gateway, adminToken, tenantAlpha, "user");
        send(HTTP, putJson(authorized(gateway, "/system/api/tenant/members/" + aliceAccountId + "/roles", adminToken)
                        .header("X-Tenant-Id", tenantAlpha),
                Map.of("roleIds", List.of(alphaUserRoleId), "owner", true)), 200);
        assertRevoked(systems, "demote", members, aliceAlphaToken);
        send(HTTP, authorized(gateway, "/system/api/tenant/members", aliceAlphaToken), 401);
        var reducedGrant = refresh(refreshEndpoint, alphaGrant, 200);
        var reducedToken = accessToken(reducedGrant);
        var reduced = jwtPayload(reducedToken);
        assertThat(reduced.path("tenant_id").asString()).isEqualTo(tenantAlpha);
        assertThat(reduced.path("roles").valueStream().map(JsonNode::asString)).containsExactly("user");
        send(HTTP, authorized(gateway, "/system/api/tenant/members", reducedToken), 403);
        send(HTTP, authorized(gateway, "/system/roles?size=5", reducedToken), 200);
        for (URI system : systems) {
            send(HTTP, authorized(system, roles, reducedToken), 200);
        }
        send(HTTP, authorized(gateway, "/accounts/" + aliceAccountId + "/freeze", adminToken)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("reason", "ADMIN")))), 204);
        assertRevoked(systems, "freeze", roles, reducedToken, true);
        var rejected = refresh(refreshEndpoint, reducedGrant, 400);
        assertThat(json(rejected).path("error").asString()).isEqualTo("invalid_grant");
        send(HTTP, authorized(gateway, "/accounts/" + aliceAccountId + "/unfreeze", adminToken)
                .method("PATCH", HttpRequest.BodyPublishers.noBody()), 204);
        String restored = loginPkce(gateway, aliceUsername, alicePassword);
        var finalGrant = switchTenant(gateway, restored, tenantAlpha);
        String finalToken = accessToken(finalGrant);
        for (URI system : systems) {
            send(HTTP, authorized(system, roles, finalToken), 200);
        }
        send(HTTP, authorized(gateway, "/accounts/" + aliceAccountId, adminToken).DELETE(), 204);
        assertRevoked(systems, "delete", roles, finalToken, true);
        refresh(refreshEndpoint, finalGrant, 400);
        verifyProductionLogs(List.of("private-outbox-marker", mailbox, phone, SERVICES.adminPassword(), alicePassword, adminToken, aliceAlphaToken,
                aliceBetaToken, reducedToken, json(reducedGrant).path("refresh_token").asString()));
        if (TenantSmokeEnvironment.reliability() && SERVICES instanceof ProductionServices cluster) {
            long id = verifyFileRoundTrip(cluster.gatewayPeer(), adminToken);
            long start = System.nanoTime();
            cluster.stopPeers();
            ReliabilityProbe.awaitHealthyRoutes(HTTP, cluster, 1);
            await().atMost(Duration.ofSeconds(90)).ignoreExceptions().untilAsserted(() ->
                    assertThat(send(HTTP, authorized(gateway, "/system/api/files/" + id, adminToken), 200).body())
                            .isEqualTo("tenant-content"));
            verifyFileRoundTrip(gateway, adminToken);
            ReliabilityProbe.afterExit(SERVICES, adminToken, start);
        }
        if (SERVICES instanceof MonolithServices mono) {
            URI writer = systems.getLast();
            long id = verifyFileRoundTrip(writer, adminToken);
            String path = "/system/api/files/" + id;
            assertThat(send(HTTP, authorized(gateway, path, adminToken), 200).body()).isEqualTo("tenant-content");
            long start = System.nanoTime();
            mono.stopWriter();
            assertThat(send(HTTP, authorized(mono.gateway(), path, adminToken), 200).body()).isEqualTo("tenant-content");
            verifyFileRoundTrip(mono.gateway(), adminToken);
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(elapsed).isLessThanOrEqualTo(300_000L);
            System.out.printf("A08 clustered=%s fileRecoveryMs=%d%n", mono.clustered(), elapsed);
            if (TenantSmokeEnvironment.reliability()) {
                ReliabilityProbe.afterExit(SERVICES, adminToken, start);
            }
        }
    }

    private static void verifyProductionLogs(List<String> sensitiveValues) {
        for (String logs : SERVICES.applicationLogs()) {
            // 只断言布尔值，避免失败报告回显容器日志或凭据。
            assertThat(logs.contains("\"@timestamp\"")).as("实例存在生产结构化日志").isTrue();
            assertThat(logs.lines().anyMatch(line -> line.contains("org.springframework.security.oauth2.server.authorization")
                    && line.contains("\"TRACE\""))).as("授权服务器禁止 TRACE").isFalse();
            for (String value : sensitiveValues) {
                assertThat(value.isBlank()).as("已采集测试凭据").isFalse();
                assertThat(logs.contains(value)).as("生产日志不得包含测试凭据原文").isFalse();
            }
        }
    }

    @Test
    @DisplayName("真实 PostgreSQL 并发校验：竞争最后成员配额、同时降级两名 Owner、唯一 Owner 账号注销待接管与恢复")
    void shouldEnforceConcurrentMemberQuotaLastOwnerAndAccountDeletionEndToEnd() throws Exception {
        URI gateway = SERVICES.gateway();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                send(HTTP, request(gateway, "/system/api/tenants"), 401));
        awaitAdminAuthorization();
        String adminToken = loginPkce(gateway, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());

        // 注册 3 个全局账号并等待 Outbox -> RabbitMQ 同步落库到 system-service
        long u1 = registerAndAwaitUser(gateway, "quota-u1", "13922220001", "quota-u1@example.com");
        long u2 = registerAndAwaitUser(gateway, "quota-u2", "13922220002", "quota-u2@example.com");
        long u3 = registerAndAwaitUser(gateway, "quota-u3", "13922220003", "quota-u3@example.com");

        // 1. 并发竞争最后一个成员配额（maxMembers=2，已有 1 人，两个 HTTP 并发请求分别添加 u2 / u3）
        String quotaTenant = "t-quota-e2e";
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", adminToken),
                Map.of("tenantId", quotaTenant, "name", "配额并发烟测租户", "maxMembers", 2)), 201);
        Long quotaUserRoleId = findTenantRoleId(gateway, adminToken, quotaTenant, "user");
        send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                        .header("X-Tenant-Id", quotaTenant),
                Map.of("accountId", u1, "roleIds", List.of(quotaUserRoleId), "owner", true)), 201);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CyclicBarrier quotaBarrier = new CyclicBarrier(2);
            Callable<HttpResponse<String>> addU2 = () -> {
                quotaBarrier.await(10, TimeUnit.SECONDS);
                return HTTP.send(postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                                .header("X-Tenant-Id", quotaTenant),
                        Map.of("accountId", u2, "roleIds", List.of(quotaUserRoleId), "owner", false)).build(),
                        HttpResponse.BodyHandlers.ofString());
            };
            Callable<HttpResponse<String>> addU3 = () -> {
                quotaBarrier.await(10, TimeUnit.SECONDS);
                return HTTP.send(postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                                .header("X-Tenant-Id", quotaTenant),
                        Map.of("accountId", u3, "roleIds", List.of(quotaUserRoleId), "owner", false)).build(),
                        HttpResponse.BodyHandlers.ofString());
            };
            List<Future<HttpResponse<String>>> quotaFutures = executor.invokeAll(List.of(addU2, addU3));
            List<HttpResponse<String>> quotaResponses = List.of(
                    quotaFutures.get(0).get(15, TimeUnit.SECONDS),
                    quotaFutures.get(1).get(15, TimeUnit.SECONDS));

            assertThat(quotaResponses.stream().map(HttpResponse::statusCode).toList())
                    .containsExactlyInAnyOrder(201, 400);
            HttpResponse<String> rejectedQuota = quotaResponses.stream()
                    .filter(r -> r.statusCode() == 400)
                    .findFirst()
                    .orElseThrow();
            assertThat(json(rejectedQuota).path("errorCode").asInt()).isEqualTo(41011);
            assertThat(countActiveMembersInDatabase(quotaTenant)).isEqualTo(2L);

            // 2. 并发同时降级两名 Owner（PostgreSQL FOR NO KEY UPDATE 串行化，恰好 1 个成功、1 个返回 41010）
            String ownersTenant = "t-owners-e2e";
            send(HTTP, postJson(authorized(gateway, "/system/api/tenants", adminToken),
                    Map.of("tenantId", ownersTenant, "name", "双Owner并发烟测租户")), 201);
            Long ownersUserRoleId = findTenantRoleId(gateway, adminToken, ownersTenant, "user");
            send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                            .header("X-Tenant-Id", ownersTenant),
                    Map.of("accountId", u1, "roleIds", List.of(ownersUserRoleId), "owner", true)), 201);
            send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                            .header("X-Tenant-Id", ownersTenant),
                    Map.of("accountId", u2, "roleIds", List.of(ownersUserRoleId), "owner", true)), 201);

            CyclicBarrier ownerBarrier = new CyclicBarrier(2);
            Callable<HttpResponse<String>> demoteU1 = () -> {
                ownerBarrier.await(10, TimeUnit.SECONDS);
                return HTTP.send(putJson(authorized(gateway, "/system/api/tenant/members/" + u1 + "/roles", adminToken)
                                .header("X-Tenant-Id", ownersTenant),
                        Map.of("roleIds", List.of(ownersUserRoleId), "owner", false)).build(),
                        HttpResponse.BodyHandlers.ofString());
            };
            Callable<HttpResponse<String>> demoteU2 = () -> {
                ownerBarrier.await(10, TimeUnit.SECONDS);
                return HTTP.send(putJson(authorized(gateway, "/system/api/tenant/members/" + u2 + "/roles", adminToken)
                                .header("X-Tenant-Id", ownersTenant),
                        Map.of("roleIds", List.of(ownersUserRoleId), "owner", false)).build(),
                        HttpResponse.BodyHandlers.ofString());
            };
            List<Future<HttpResponse<String>>> ownerFutures = executor.invokeAll(List.of(demoteU1, demoteU2));
            List<HttpResponse<String>> ownerResponses = List.of(
                    ownerFutures.get(0).get(15, TimeUnit.SECONDS),
                    ownerFutures.get(1).get(15, TimeUnit.SECONDS));

            assertThat(ownerResponses.stream().map(HttpResponse::statusCode).toList())
                    .containsExactlyInAnyOrder(200, 400);
            HttpResponse<String> rejectedDemote = ownerResponses.stream()
                    .filter(r -> r.statusCode() == 400)
                    .findFirst()
                    .orElseThrow();
            assertThat(json(rejectedDemote).path("errorCode").asInt()).isEqualTo(41010);
            assertThat(countActiveOwnersInDatabase(ownersTenant)).isEqualTo(1L);
        }

        // 3. 唯一活跃 Owner 真实账号注销：Auth -> Outbox -> RabbitMQ -> System 清理成员、不静默提权普通成员，平台超管可接管恢复
        String orphanTenant = "t-orphan-e2e";
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", adminToken),
                Map.of("tenantId", orphanTenant, "name", "唯一Owner注销烟测租户")), 201);
        Long orphanUserRoleId = findTenantRoleId(gateway, adminToken, orphanTenant, "user");
        send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                        .header("X-Tenant-Id", orphanTenant),
                Map.of("accountId", u1, "roleIds", List.of(orphanUserRoleId), "owner", false)), 201);

        // 加人先锁住账号，在等待租户锁期间发起注销。加人提交后，注销事件必须清理这条新关系。
        try (var conn = SERVICES.systemDatabase();
             var lock = conn.prepareStatement("SELECT tenant_id FROM sys_tenant WHERE tenant_id = ? FOR UPDATE")) {
            conn.setAutoCommit(false);
            lock.setString(1, orphanTenant);
            try (var rows = lock.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
            var request = postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                            .header("X-Tenant-Id", orphanTenant),
                    Map.of("accountId", u3, "roleIds", List.of(orphanUserRoleId), "owner", true));
            var response = HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
            awaitLockWaiter(conn);
            send(HTTP, authorized(gateway, "/accounts/" + u3, adminToken).DELETE(), 204);
            conn.commit();
            assertThat(response.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        }

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(countAccountMembershipsInDatabase(u3)).isZero();
            assertThat(countActiveOwnersInDatabase(orphanTenant)).isZero();
            assertThat(countActiveMembersInDatabase(orphanTenant)).isEqualTo(1L);
        });

        var replay = send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", adminToken)
                        .header("X-Tenant-Id", orphanTenant),
                Map.of("accountId", u3, "roleIds", List.of(orphanUserRoleId), "owner", true)), 404);
        assertThat(json(replay).path("errorCode").asInt()).isEqualTo(10001);
        assertThat(countAccountMembershipsInDatabase(u3)).isZero();
        assertThat(countActiveMembersInDatabase(orphanTenant)).isEqualTo(1L);

        // 平台超级管理员显式将 u1 提升为新 Owner 完成接管
        var takeoverResp = send(HTTP, putJson(authorized(gateway, "/system/api/tenant/members/" + u1 + "/roles", adminToken)
                        .header("X-Tenant-Id", orphanTenant),
                Map.of("roleIds", List.of(orphanUserRoleId), "owner", true)), 200);
        assertThat(json(takeoverResp).path("owner").asBoolean()).isTrue();
        assertThat(countActiveOwnersInDatabase(orphanTenant)).isEqualTo(1L);

        // 两个账号在重叠的租户集合内并发注销。
        var first = HTTP.sendAsync(authorized(gateway, "/accounts/" + u1, adminToken).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        var second = HTTP.sendAsync(authorized(gateway, "/accounts/" + u2, adminToken).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(second.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(countAccountMembershipsInDatabase(u1)).isZero();
            assertThat(countAccountMembershipsInDatabase(u2)).isZero();
        });
        try (var conn = SERVICES.systemDatabase(); var query = conn.createStatement();
             var rows = query.executeQuery("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getLong(1)).isZero();
        }
    }

    @Test
    @DisplayName("添加成员等待账号注销提交，随后拒绝补回成员及指定该账号为初始 Owner")
    void shouldRejectMembershipAndOwnerWhenDeletionCommitsFirst() throws Exception {
        URI gateway = SERVICES.gateway();
        awaitAdminAuthorization();
        String admin = loginPkce(gateway, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
        String tenant = "t-lifecycle";
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", admin),
                Map.of("tenantId", tenant, "name", "注销竞争", "maxMembers", 1)), 201);
        long accountId = 900000091L;
        try (var conn = SERVICES.systemDatabase();
             var insert = conn.prepareStatement("INSERT INTO sys_account_lifecycle (account_id, deleted) VALUES (?, true)")) {
            conn.setAutoCommit(false);
            insert.setLong(1, accountId);
            insert.executeUpdate();
            var request = postJson(authorized(gateway, "/system/api/tenant/members", admin)
                    .header("X-Tenant-Id", tenant), Map.of("accountId", accountId, "owner", true));
            var response = HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
            awaitLockWaiter(conn);
            conn.commit();
            assertThat(response.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(404);
        }
        var owner = send(HTTP, postJson(authorized(gateway, "/system/api/tenants", admin),
                Map.of("tenantId", "t-no-owner", "name", "无效初始所有者", "ownerAccountId", accountId)), 404);
        assertThat(json(owner).path("errorCode").asInt()).isEqualTo(10001);
        assertThat(countAccountMembershipsInDatabase(accountId)).isZero();
        assertThat(countActiveMembersInDatabase(tenant)).isZero();
        // 尚未收到注册事件的其他账号可正常占用唯一的空位。
        send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", admin)
                .header("X-Tenant-Id", tenant), Map.of("accountId", accountId + 1, "owner", true)), 201);
        assertThat(countActiveMembersInDatabase(tenant)).isEqualTo(1L);
        try (var conn = SERVICES.systemDatabase(); var query = conn.createStatement();
             var rows = query.executeQuery("""
                     SELECT (SELECT count(*) FROM sys_tenant WHERE tenant_id = 't-no-owner')
                          + (SELECT count(*) FROM sys_role WHERE tenant_id = 't-no-owner')
                     """)) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getLong(1)).isZero();
        }
    }

    private static void awaitLockWaiter(Connection conn) throws Exception {
        try (var waiting = conn.prepareStatement("""
                SELECT EXISTS (SELECT 1 FROM pg_locks
                WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                """)) {
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                try (var rows = waiting.executeQuery()) {
                    return rows.next() && rows.getBoolean(1);
                }
            });
        }
    }

    private static long registerAndAwaitUser(URI gateway, String username, String phone, String email)
            throws IOException, InterruptedException {
        var registerResp = send(HTTP, postJson(request(gateway, "/accounts/register"),
                Map.of("username", username,
                        "password", "Password#12345",
                        "phone", phone,
                        "email", email,
                        "nickname", username)), 201);
        long accountId = json(registerResp).path("accountId").asLong();
        assertThat(accountId).isPositive();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            try (var conn = SERVICES.systemDatabase();
                 var ps = conn.prepareStatement("SELECT id FROM sys_user WHERE account_id = ?")) {
                ps.setLong(1, accountId);
                try (var rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                }
            }
        });
        return accountId;
    }

    private static long countActiveMembersInDatabase(String tenantId) throws Exception {
        try (var conn = SERVICES.systemDatabase();
             var ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM sys_tenant_member WHERE tenant_id = ? AND status = 'ACTIVE'")) {
            ps.setString(1, tenantId);
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private static long countActiveOwnersInDatabase(String tenantId) throws Exception {
        try (var conn = SERVICES.systemDatabase();
             var ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM sys_tenant_member WHERE tenant_id = ? AND owner = true AND status = 'ACTIVE'")) {
            ps.setString(1, tenantId);
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private static long countAccountMembershipsInDatabase(long accountId) throws Exception {
        try (var conn = SERVICES.systemDatabase();
             var ps = conn.prepareStatement("SELECT COUNT(*) FROM sys_tenant_member WHERE account_id = ?")) {
            ps.setLong(1, accountId);
            try (var rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    private static Long findTenantRoleId(URI gateway, String adminToken, String tenantId, String roleCode)
            throws IOException, InterruptedException {
        var rolesResp = json(send(HTTP, authorized(gateway, "/system/roles/query?roleCode=" + roleCode, adminToken)
                .header("X-Tenant-Id", tenantId), 200));
        return rolesResp.path("content").valueStream()
                .filter(node -> roleCode.equals(node.path("roleCode").asString()))
                .map(node -> node.path("id").asLong())
                .findFirst()
                .orElseThrow(() -> new AssertionError("未找到租户 " + tenantId + " 的角色 " + roleCode));
    }

    private static void verifyAnnouncementPrecision(
            URI gateway, String tenant, long accountId, String alpha, String beta) throws Exception {
        // 同一毫秒相差 1 微秒，数据库游标已读到第一条。首次读取回源，第二次必须保留同一边界。
        try (var conn = SERVICES.systemDatabase();
             var insert = conn.prepareStatement("""
                     INSERT INTO announcement (tenant_id, category, target_type, title, content, publish_time,
                                               revoked, create_time, version)
                     VALUES (?, 'SYSTEM', 'ALL', '早', 'a', timestamp '2026-01-01 10:00:00.123456', false, now(), 0),
                            (?, 'SYSTEM', 'ALL', '晚', 'b', timestamp '2026-01-01 10:00:00.123457', false, now(), 0)
                     """);
             var cursor = conn.prepareStatement("""
                     INSERT INTO user_announcement_cursor (tenant_id, user_id, last_read_publish_time, create_time, version)
                     VALUES (?, ?, timestamp '2026-01-01 10:00:00.123456', now(), 0)
                     """)) {
            insert.setString(1, tenant);
            insert.setString(2, tenant);
            insert.executeUpdate();
            cursor.setString(1, tenant);
            cursor.setLong(2, accountId);
            cursor.executeUpdate();
        }
        String path = "/system/announcements";
        String count = path + "/unread-count";
        assertThat(json(send(HTTP, authorized(gateway, count, alpha), 200)).path("count").asLong()).isEqualTo(1);
        var list = json(send(HTTP, authorized(gateway, path, alpha), 200));
        assertThat(list.valueStream().map(node -> node.path("isRead").asBoolean())).containsExactly(false, true);
        assertThat(json(send(HTTP, authorized(gateway, count, beta), 200)).path("count").asLong()).isZero();
        // 仅在本测试的临时数据库延迟到提交时失败，避免只测到业务方法提前抛错。
        try (var conn = SERVICES.systemDatabase(); var stmt = conn.createStatement()) {
            stmt.execute("CREATE SEQUENCE smoke_cursor_attempts");
            stmt.execute("""
                    CREATE FUNCTION smoke_reject_cursor_commit() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        PERFORM nextval('smoke_cursor_attempts');
                        RAISE EXCEPTION 'smoke rollback cursor';
                    END
                    $$
                    """);
            stmt.execute("""
                    CREATE CONSTRAINT TRIGGER smoke_reject_cursor_commit AFTER UPDATE ON user_announcement_cursor
                    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.user_id = %d)
                    EXECUTE FUNCTION smoke_reject_cursor_commit()
                    """.formatted(accountId));
            try {
                var failure = HTTP.send(authorized(gateway, path + "/read-all", alpha)
                        .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
                assertThat(failure.statusCode()).isBetween(500, 599);
                try (var attempts = stmt.executeQuery("SELECT is_called FROM smoke_cursor_attempts")) {
                    assertThat(attempts.next() && attempts.getBoolean(1)).as("已触发提交失败").isTrue();
                }
                assertThat(json(send(HTTP, authorized(gateway, count, alpha), 200)).path("count").asLong()).isEqualTo(1);
                assertThat(json(send(HTTP, authorized(gateway, path, alpha), 200)).valueStream()
                        .map(node -> node.path("isRead").asBoolean())).containsExactly(false, true);
            } finally {
                stmt.execute("DROP TRIGGER smoke_reject_cursor_commit ON user_announcement_cursor");
                stmt.execute("DROP FUNCTION smoke_reject_cursor_commit()");
                stmt.execute("DROP SEQUENCE smoke_cursor_attempts");
            }
        }
        send(HTTP, authorized(gateway, path + "/read-all", alpha).POST(HttpRequest.BodyPublishers.noBody()), 200);
        assertThat(json(send(HTTP, authorized(gateway, count, alpha), 200)).path("count").asLong()).isZero();
        assertThat(json(send(HTTP, authorized(gateway, path, alpha), 200)).valueStream()
                .map(node -> node.path("isRead").asBoolean())).containsExactly(true, true);
    }

    private static void verifySharedDictionary(URI gateway, String admin, List<String> tenants) throws Exception {
        String batch = "/system/dicts/types?dictTypes=NOTICE_TYPE,OPERATION_TYPE";
        String single = "/system/dicts/type/OPERATION_TYPE";
        for (String token : tenants) {
            assertThat(json(send(HTTP, authorized(gateway, batch, token), 200)).valueStream()
                    .map(item -> item.path("dictType").asString())).containsExactly("NOTICE_TYPE");
        }
        var created = send(HTTP, postJson(authorized(gateway, "/system/dicts", admin),
                Map.of("dictType", "OPERATION_TYPE", "dictName", "操作类型")), 201);
        String path = "/system/dicts/" + json(created).path("id").asLong();
        for (String name : List.of("操作类型", "调整后的操作类型")) {
            if (!"操作类型".equals(name)) {
                send(HTTP, putJson(authorized(gateway, path, admin), Map.of("dictName", name)), 200);
            }
            for (String token : tenants) {
                assertThat(json(send(HTTP, authorized(gateway, single, token), 200)).path("dictName").asString())
                        .isEqualTo(name);
                assertThat(json(send(HTTP, authorized(gateway, batch, token), 200)).valueStream()
                        .map(item -> item.path("dictName").asString())).containsExactlyInAnyOrder("全局烟测字典", name);
            }
        }
        send(HTTP, authorized(gateway, path, admin).DELETE(), 204);
        for (String token : tenants) {
            send(HTTP, authorized(gateway, single, token), 404);
            assertThat(json(send(HTTP, authorized(gateway, batch, token), 200)).valueStream()
                    .map(item -> item.path("dictType").asString())).containsExactly("NOTICE_TYPE");
        }
    }

    private static void verifyDataScope(URI gateway, String admin, String token, String tenant,
            long role, long actor, long foreign) throws Exception {
        long own = verifyFileRoundTrip(gateway, token);
        try (var database = SERVICES.systemDatabase(); var sql = database.prepareStatement("""
                INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,object_key,original_name,uploaded_by)
                    VALUES(998812,?,false,now(),13,0,'smoke','other/fixture','other.txt','999999')
                """)) {
            sql.setString(1, tenant);
            sql.executeUpdate();
        }
        String config = "/system/roles/" + role + "/data-scope";
        send(HTTP, putJson(authorized(gateway, config, token), Map.of("scope", "ALL", "owners", List.of())), 403);
        send(HTTP, putJson(authorized(gateway, config, admin).header("X-Tenant-Id", tenant),
                Map.of("scope", "CUSTOM", "owners", List.of(999999L))), 400);
        for (String range : List.of("SELF", "ALL", "CUSTOM")) {
            boolean all = "ALL".equals(range);
            send(HTTP, putJson(authorized(gateway, config, admin).header("X-Tenant-Id", tenant),
                    Map.of("scope", range, "owners", "CUSTOM".equals(range) ? List.of(actor) : List.of())), 200);
            for (String path : List.of("page", "export")) {
                var items = json(send(HTTP, authorized(gateway, "/system/api/files/" + path, token), 200));
                var ids = items.path("items").valueStream().map(row -> row.path("id").asLong()).toList();
                assertThat(ids).contains(own).doesNotContain(foreign);
                assertThat(ids.contains(998812L)).isEqualTo(all);
            }
            send(HTTP, authorized(gateway, "/system/api/files/" + foreign, token).DELETE(), 404);
            send(HTTP, authorized(gateway, "/system/api/files/998812", token).DELETE(), all ? 400 : 404);
        }
        send(HTTP, authorized(gateway, "/system/api/files/" + own, token).DELETE(), 204);
    }

    private static void verifyPlatformContracts(URI gateway, String admin, String alpha, String beta, long file)
            throws Exception {
        for (String path : List.of("/page", "/export")) {
            String url = "/system/api/files" + path;
            assertThat(json(send(HTTP, authorized(gateway, url, alpha), 200)).path("items")
                    .valueStream().map(row -> row.path("id").asLong())).contains(file);
            assertThat(json(send(HTTP, authorized(gateway, url, beta), 200)).path("total").asLong()).isZero();
        }
        String resource = "/system/api/files/" + file;
        send(HTTP, authorized(gateway, resource, beta), 404);
        send(HTTP, authorized(gateway, resource, beta).DELETE(), 404);
        String page = "/system/roles/page";
        var roles = json(send(HTTP, authorized(gateway, page + "?size=1&sort=roleName,desc", alpha), 200));
        assertThat(roles.path("items").size()).isOne();
        assertThat(roles.path("page").asInt()).isZero();
        assertThat(roles.path("total").asLong()).isEqualTo(roles.path("totalPages").asLong()).isPositive();
        for (String query : List.of("size=101", "page=-1", "sort=password,asc")) {
            assertThat(json(send(HTTP, authorized(gateway, page + "?" + query, alpha), 400))
                    .path("errorCode").asInt()).isEqualTo(400);
        }

        String tenant = "t-invite";
        String tenants = "/system/api/tenants";
        String base = tenants + "/" + tenant;
        send(HTTP, postJson(authorized(gateway, tenants, admin),
                Map.of("tenantId", tenant, "name", "邀请测试", "maxMembers", 1)), 201);
        String invites = "/system/api/tenant/invitations";
        Long adminRole = findTenantRoleId(gateway, admin, tenant, "admin");
        Long userRole = findTenantRoleId(gateway, admin, tenant, "user");
        send(HTTP, postJson(authorized(gateway, invites, admin).header("X-Tenant-Id", tenant),
                Map.of("roleId", adminRole)), 400);
        var issued = send(HTTP, postJson(authorized(gateway, invites, admin).header("X-Tenant-Id", tenant),
                Map.of("roleId", userRole)), 201);
        assertThat(issued.headers().firstValue("Cache-Control")).hasValue("no-store");
        String token = json(issued).path("token").asString();
        send(HTTP, postJson(authorized(gateway, invites + "/accept", alpha), Map.of("token", token)), 200);
        assertThat(json(send(HTTP, postJson(authorized(gateway, invites + "/accept", beta),
                Map.of("token", token)), 400)).path("errorCode").asInt()).isEqualTo(41015);
        String change = base + "/lifecycle/";
        send(HTTP, postJson(authorized(gateway, change + "REQUEST_CLOSURE", admin), Map.of()), 200);
        var role = Map.of("roleName", "冻结测试", "roleCode", "freeze_probe", "roleDesc", "fixture", "sortOrder", 9);
        send(HTTP, postJson(authorized(gateway, "/system/roles", admin).header("X-Tenant-Id", tenant), role), 403);
        send(HTTP, fileUpload(gateway, admin).header("X-Tenant-Id", tenant), 403);
        try (var db = SERVICES.systemDatabase(); var statement = db.createStatement();
             var result = statement.executeQuery("""
                     SELECT (SELECT count(*) FROM sys_role WHERE tenant_id='t-invite' AND role_code='freeze_probe')
                          + (SELECT count(*) FROM sys_file WHERE tenant_id='t-invite')
                          + (SELECT count(*) FROM sys_pending_file_upload WHERE tenant_id='t-invite')
                     """)) {
            assertThat(result.next()).isTrue();
            assertThat(result.getLong(1)).isZero();
        }
        send(HTTP, postJson(authorized(gateway, base + "/activate", admin), Map.of()), 403);
        send(HTTP, authorized(gateway, base + "/members/export", admin), 403);
        send(HTTP, postJson(authorized(gateway, change + "CANCEL_CLOSURE", admin), Map.of()), 200);
        send(HTTP, postJson(authorized(gateway, "/system/roles", admin).header("X-Tenant-Id", tenant), role), 201);
        send(HTTP, fileUpload(gateway, admin).header("X-Tenant-Id", tenant), 201);
        assertThat(json(send(HTTP, authorized(gateway, base + "/members/export", admin), 200))
                .path("total").asLong()).isOne();
    }

    private static HttpRequest.Builder fileUpload(URI gateway, String token) {
        String boundary = "tenant-file";
        String multipart = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                + "filename=\"tenant.txt\"\r\nContent-Type: text/plain\r\n\r\ntenant-content\r\n--" + boundary + "--\r\n";
        return authorized(gateway, "/system/api/files", token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(multipart));
    }

    private static long verifyFileRoundTrip(URI gateway, String token) throws Exception {
        var upload = send(HTTP, fileUpload(gateway, token), 201);
        long id = json(upload).path("id").asLong();
        assertThat(id).isPositive();
        assertThat(send(HTTP, authorized(gateway, "/system/api/files/" + id, token), 200).body())
                .isEqualTo("tenant-content");
        return id;
    }

    private static WebSocket connectStomp(URI gateway, String token, List<String> frames) throws Exception {
        URI wsUri = URI.create("ws://" + gateway.getAuthority() + "/system/ws-stomp");
        WebSocket.Listener listener = new WebSocket.Listener() {
            private final StringBuilder buffer = new StringBuilder();

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                buffer.append(data);
                if (last) {
                    frames.add(buffer.toString());
                    buffer.setLength(0);
                }
                return WebSocket.Listener.super.onText(webSocket, data, last);
            }
        };

        WebSocket ws = HTTP.newWebSocketBuilder()
                .header("Origin", ProductionServices.CORS_ORIGIN)
                .buildAsync(wsUri, listener)
                .get(10, TimeUnit.SECONDS);

        ws.sendText("CONNECT\naccept-version:1.2\nheart-beat:0,0\nAuthorization:Bearer " + token + "\n\n\u0000", true)
                .get(5, TimeUnit.SECONDS);
        return ws;
    }

    private static void verifyStompRejected(URI gateway, String token) throws Exception {
        List<String> frames = new CopyOnWriteArrayList<>();
        WebSocket ws = connectStomp(gateway, token, frames);
        try {
            await().atMost(Duration.ofSeconds(10)).until(() -> frames.stream().anyMatch(f -> f.startsWith("ERROR")));
            assertThat(frames.stream().noneMatch(f -> f.startsWith("CONNECTED"))).isTrue();
        } finally {
            ws.abort();
        }
    }

    private static void verifyStompTenantSubscriptionIsolation(
            URI gateway, String alphaToken, String allowedTenant, String forbiddenTenant) throws Exception {
        List<String> frames = new CopyOnWriteArrayList<>();
        WebSocket ws = connectStomp(gateway, alphaToken, frames);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(frames.stream().anyMatch(f -> f.startsWith("CONNECTED"))).isTrue());

        ws.sendText("SUBSCRIBE\nid:sub-ok\ndestination:/topic/tenants/" + allowedTenant + "/announcements\n\n\u0000", true)
                .get(5, TimeUnit.SECONDS);
        ws.sendText("SUBSCRIBE\nid:sub-bad\ndestination:/topic/tenants/" + forbiddenTenant + "/announcements\n\n\u0000", true)
                .get(5, TimeUnit.SECONDS);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(frames.stream().anyMatch(f -> f.startsWith("ERROR"))).isTrue());
    }

    private static void assertRevoked(List<URI> systems, String operation, String path, String token)
            throws IOException, InterruptedException {
        assertRevoked(systems, operation, path, token, false);
    }

    private static void assertRevoked(List<URI> systems, String operation, String path, String token, boolean async)
            throws IOException, InterruptedException {
        long start = System.nanoTime();
        // 冻结和注销允许事件传播。每个副本首次拒绝后不得再放行，窗口结束后再测一轮。
        boolean[] denied = new boolean[systems.size()];
        while (true) {
            boolean finalRound = System.nanoTime() - start >= Duration.ofSeconds(5).toNanos();
            for (int i = 0; i < systems.size(); i++) {
                long sent = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                var request = authorized(systems.get(i), path, token).build();
                var response = HTTP.send(request, HttpResponse.BodyHandlers.discarding());
                long received = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                System.out.printf("A05 %s instance=%d sentMs=%d receivedMs=%d status=%d%n",
                        operation, i + 1, sent, received, response.statusCode());
                if (!denied[i]) {
                    assertThat(received).isLessThanOrEqualTo(5000);
                    if (async && !finalRound && response.statusCode() == 200) {
                        continue;
                    }
                }
                assertThat(response.statusCode()).isEqualTo(401);
                denied[i] = true;
            }
            if (finalRound) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(async ? 150 : 350);
        }
    }

    private static HttpResponse<String> refresh(URI auth, HttpResponse<String> grant, int expected)
            throws IOException, InterruptedException {
        String refreshToken = json(grant).path("refresh_token").asString("");
        assertThat(refreshToken.isBlank()).isFalse();
        var request = postForm(request(auth, "/oauth2/token"), Map.of(
                "grant_type", "refresh_token", "client_id", "eagleWeb", "refresh_token", refreshToken));
        var response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("refresh_token").isEqualTo(expected);
        return response;
    }

    private static HttpResponse<String> switchTenant(URI gateway, String subjectToken, String targetTenantId)
            throws IOException, InterruptedException {
        var req = postForm(request(gateway, "/oauth2/token"), Map.of(
                "grant_type", "tenant_switch",
                "client_id", "eagleWeb",
                "subject_token", subjectToken,
                "tenant_id", targetTenantId));
        return send(HTTP, req, 200);
    }

    private static void awaitAdminAuthorization() throws IOException, InterruptedException {
        if (!(SERVICES instanceof ProductionServices services)) {
            // 单体不开放内部 HTTP 接口。先等待本地管理员投影，再通过 PKCE 校验实际权限。
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                try (var conn = SERVICES.systemDatabase();
                     var ps = conn.prepareStatement("SELECT account_id FROM sys_user WHERE username = ?")) {
                    ps.setString(1, ProductionServices.ADMIN_USERNAME);
                    try (var rows = ps.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                    }
                }
            });
            return;
        }
        String toAuth = serviceToken(services, "system-to-auth", "accounts.read", services.systemToAuthSecret());
        var admin = json(send(HTTP, authorized(services.auth(), "/internal/accounts/by-username/" + ProductionServices.ADMIN_USERNAME, toAuth), 200));
        long adminId = admin.path("accountId").asLong();
        assertThat(adminId).isPositive();
        String toSystem = serviceToken(services, "auth-to-system", "authorization.read", services.authToSystemSecret());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var authorization = json(send(HTTP, authorized(services.system(), "/internal/authorization/" + adminId, toSystem), 200));
            assertThat(authorization.path("roleCodes").valueStream().map(JsonNode::asString))
                    .contains("super_admin", "admin");
        });
    }

    private static String serviceToken(ProductionServices services, String clientId, String scope, String secret)
            throws IOException, InterruptedException {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        var token = postForm(request(services.auth(), "/oauth2/token").header("Authorization", "Basic " + basic),
                Map.of("grant_type", "client_credentials", "scope", scope));
        return accessToken(send(HTTP, token, 200));
    }

    private static String loginPkce(URI gateway, String username, String password)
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

        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build()) {
            URI loginRedirect = redirect(client, request(gateway, authorize).header("Accept", "text/html"));
            assertThat(loginRedirect).isEqualTo(gateway.resolve("/login"));
            send(client, request(gateway, "/login"), 200);
            var login = postForm(request(gateway, "/login"),
                    Map.of("username", username, "password", password));
            URI resumed = redirect(client, login);
            String code = authorizationCode(redirect(client, request(gateway, resumed.toString())), state);
            var exchange = postForm(request(gateway, "/oauth2/token"), Map.of(
                    "grant_type", "authorization_code", "code", code, "code_verifier", verifier,
                    "client_id", "eagleWeb", "redirect_uri", REDIRECT_URI));
            return accessToken(send(client, exchange, 200));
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
                .findFirst().orElseThrow(() -> new AssertionError("登录未返回授权码"));
    }

    private static JsonNode jwtPayload(String jwt) {
        String[] segments = jwt.split("[.]", 3);
        assertThat(segments.length).isEqualTo(3);
        return JSON.readTree(Base64.getUrlDecoder().decode(segments[1]));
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

    private static HttpRequest.Builder putJson(HttpRequest.Builder request, Map<String, ?> body) {
        return request.header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder builder, int expectedStatus)
            throws IOException, InterruptedException {
        HttpRequest request = builder.build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s body=%s", request.method(), request.uri().getPath(), response.body())
                .isEqualTo(expectedStatus);
        return response;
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
