package com.eagle.smoke;

import java.net.URI;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;

/** 独立建库验证默认落点和撤销责任人。完整候选仍执行多副本和故障场景。 */
public final class TenantSelectionAuditProbe {
    private TenantSelectionAuditProbe() {}

    public static void main(String[] args) throws Exception {
        var temp = Files.createTempDirectory("eagle-selection-");
        try (SERVICES; HTTP) {
            SERVICES.start(temp);
            URI gateway = SERVICES.gateway();
            if (SERVICES instanceof ProductionServices cluster) {
                ReliabilityProbe.awaitRegisteredRoutes(HTTP, cluster, 1, gateway);
            }
            awaitAdminAuthorization();
            String admin = loginPkce(gateway, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
            String username = "selection-probe";
            String password = "Password#12345";
            long account = registerAndAwaitUser(gateway, username, "13922220018", "selection@example.invalid");
            for (String tenant : List.of("t-alpha", "t-beta")) {
                send(HTTP, postJson(authorized(gateway, "/system/api/tenants", admin),
                        Map.of("tenantId", tenant, "name", tenant)), 201);
                long role = findTenantRoleId(gateway, admin, tenant, "admin");
                send(HTTP, postJson(authorized(gateway, "/system/api/tenant/members", admin)
                                .header("X-Tenant-Id", tenant),
                        Map.of("accountId", account, "roleIds", List.of(role), "owner", true)), 201);
            }
            String base = loginPkce(gateway, username, password);
            long start = System.nanoTime();
            String alpha = accessToken(switchTenant(gateway, base, "t-alpha"));
            String beta = accessToken(switchTenant(gateway, alpha, "t-beta"));
            verifyRecentSelection(gateway, beta, username, password, account, start);

            if (SERVICES instanceof ProductionServices cluster) {
                cluster.startPeers();
                ReliabilityProbe.awaitRegisteredRoutes(HTTP, cluster, 2, gateway);
                var systems = List.of(cluster.system(), cluster.systemPeer());
                MessageReadProbe.verify(systems, alpha, beta);
                verifyRevocationAudit(gateway, systems, cluster.auth(), admin, account, alpha);
            } else if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
                var peer = mono.startPeer();
                MessageReadProbe.verify(List.of(gateway, peer), alpha, beta);
                verifyRevocationAudit(gateway, List.of(gateway, peer), peer, admin, account, alpha);
            } else {
                MessageReadProbe.verify(List.of(gateway), alpha, beta);
                verifyRevocationAudit(gateway, List.of(gateway), gateway, admin, account, alpha);
            }
            // 最近成功选择的 B 随后停用，登录应按当前可用成员重新决策。
            send(HTTP, authorized(gateway, "/system/api/tenants/t-beta/suspend", admin)
                    .POST(java.net.http.HttpRequest.BodyPublishers.noBody()), 204);
            assertThat(jwtPayload(loginPkce(gateway, username, password)).path("tenant_id").asString())
                    .isIn("0", "t-alpha");
            System.out.println("V03 unavailableExcluded=true");
        } finally {
            try (var paths = Files.list(temp)) {
                for (var file : paths.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(temp);
        }
    }
}
