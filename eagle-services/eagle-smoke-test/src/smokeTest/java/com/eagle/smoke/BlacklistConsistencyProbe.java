package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 仅在当前冒烟套件独占的 Redis 中模拟邮件黑名单同步漏写与迟到。 */
final class BlacklistConsistencyProbe {

    static void verify(URI gateway, String admin, List<URI> authNodes) throws Exception {
        String email = "rule-" + UUID.randomUUID() + "@example.invalid";
        String path = "/auth/admin/blacklist";
        var added = send(HTTP, postJson(authorized(gateway, path, admin),
                Map.of("type", "EMAIL", "value", email, "reason", "consistency")), 201);
        long id = json(added).path("id").asLong();
        await().atMost(Duration.ofSeconds(10)).until(() -> member("SISMEMBER", email));
        var registration = Map.of("username", "rule-test", "password", "Password#12345",
                "phone", "13922558001", "email", email, "nickname", "rule-test");
        for (URI node : authNodes) {
            assertThat(member("SREM", email)).isTrue();
            var response = send(HTTP, postJson(HttpRequest.newBuilder(node.resolve("/accounts/register")),
                    registration), 500);
            assertThat(json(response).path("errorCode").asInt()).isEqualTo(11041);
            await().atMost(Duration.ofSeconds(10)).until(() -> member("SISMEMBER", email));
        }
        send(HTTP, authorized(gateway, path + "/" + id, admin).DELETE(), 204);
        await().atMost(Duration.ofSeconds(10)).until(() -> !member("SISMEMBER", email));
        assertThat(member("SADD", email)).isTrue();
        var allowed = send(HTTP, postJson(HttpRequest.newBuilder(gateway.resolve("/accounts/register")),
                registration), 201);
        assertThat(json(allowed).path("accountId").asLong()).isPositive();
        await().atMost(Duration.ofSeconds(10)).until(() -> !member("SISMEMBER", email));
        System.out.printf("blacklist consistency nodes=%d missingRepaired=true staleRemoved=true%n", authNodes.size());
    }

    private static boolean member(String operation, String value) throws Exception {
        var result = SERVICES.cache().execInContainer("redis-cli", "--no-auth-warning", "-a",
                SERVICES.cachePassword(), operation, "auth:blacklist:EMAIL", value);
        assertThat(result.getExitCode()).isZero();
        String reply = result.getStdout().trim();
        assertThat(reply).isIn("0", "1");
        return reply.equals("1");
    }
}
