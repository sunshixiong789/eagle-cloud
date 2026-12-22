package com.eagle.smoke;

import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;

/** 成员属于两个租户，分别观察当前租户列表、监控页与平台监控页。 */
final class OnlineScopeProbe {
    private static final String MONITOR = "/system/monitor/online-users";

    static void verify(URI gateway, String platform, String observer) throws Exception {
        String other = "t-presence";
        send(HTTP, postJson(authorized(gateway, "/system/api/tenants", platform),
                Map.of("tenantId", other, "name", "在线状态对照")), 201);
        long account = registerAndAwaitUser(gateway, "presence-user", "13911117865", "presence@example.com");
        // 新账号没有最近活跃租户时按入租顺序登录。先加入 B，避免首次登录已持有 A 会话。
        for (String tenant : List.of(other, "t-alpha")) {
            long role = findTenantRoleId(gateway, platform, tenant, "user");
            send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", platform)
                            .header("X-Tenant-Id", tenant),
                    Map.of("accountId", account, "roleIds", List.of(role), "owner", false)), 201);
        }
        assertScope(gateway, platform, observer, account, false, false);
        String initial = loginPkce(gateway, "presence-user", "Password#12345");
        assertThat(jwtPayload(initial).path("tenant_id").asString()).isEqualTo(other);
        String beta = accessToken(switchTenant(gateway, initial, other));
        assertThat(jwtPayload(beta).path("tenant_id").asString()).isEqualTo(other);
        assertScope(gateway, platform, observer, account, false, true);
        String alpha = accessToken(switchTenant(gateway, initial, "t-alpha"));
        assertThat(jwtPayload(alpha).path("tenant_id").asString()).isEqualTo("t-alpha");
        assertScope(gateway, platform, observer, account, true, true);
        logout(gateway, platform, alpha);
        assertScope(gateway, platform, observer, account, false, true);
        send(HTTP, authorized(gateway, "/system/roles", beta), 200);
        logout(gateway, platform, beta);
        logout(gateway, platform, initial);
        assertScope(gateway, platform, observer, account, false, false);
        System.out.println("U01 phases=5 lists=2 tenant=0,0,1,0,0 global=0,1,1,1,0");
    }

    private static void logout(URI gateway, String admin, String token) throws Exception {
        String id = jwtPayload(token).path("jti").asString();
        send(HTTP, authorized(gateway, MONITOR + "/" + id, admin).DELETE(), 204);
    }

    private static void assertScope(URI gateway, String platform, String observer, long account,
                                    boolean local, boolean global) throws Exception {
        for (String path : List.of("/system/users", "/system/users/query")) {
            var rows = json(send(HTTP, authorized(gateway, path, observer), 200)).path("content");
            var member = rows.valueStream().filter(row -> row.path("accountId").asLong() == account)
                    .findFirst().orElseThrow();
            assertThat(member.path("online").asBoolean()).as(path).isEqualTo(local);
            assertThat(member.path("loginStatus").asString()).as(path).isEqualTo(local ? "ONLINE" : "OFFLINE");
        }
        JsonNode tenant = json(send(HTTP, authorized(gateway, MONITOR, observer), 200));
        assertThat(tenant.path("totalCount").asLong()).isEqualTo(local ? 2L : 1L);
        assertThat(contains(tenant, account)).isEqualTo(local);
        assertThat(contains(json(send(HTTP, authorized(gateway, MONITOR, platform), 200)), account)).isEqualTo(global);
    }

    private static boolean contains(JsonNode monitor, long account) {
        return monitor.path("users").valueStream().anyMatch(row -> row.path("userId").asLong() == account);
    }

    private OnlineScopeProbe() {
    }
}
