package com.eagle.smoke;

import java.time.Duration;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 独占 Lite 回退窗口。待旧写入端退出后让新版重建，并逐项比对旧版真实签发的会话。 */
final class PreviousSessionProbe {
    private static final String MONITOR = "/system/monitor/online-users";

    static void invalidate(MonolithServices mono) throws Exception {
        redis(mono, "return redis.call('del','online:v2:ready')", "");
    }

    static long deadline(MonolithServices mono, String token) throws Exception {
        long expires = Long.parseLong(redis(mono, "return redis.call('pexpiretime','online:users:'..ARGV[1])",
                jwtPayload(token).path("jti").asString()));
        assertThat(expires).isPositive();
        return expires;
    }

    static void verify(MonolithServices mono, String previous, String current, long previousDeadline) throws Exception {
        String jti = jwtPayload(previous).path("jti").asString();
        var gateway = mono.gateway();
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> assertThat(redis(mono, """
                local epoch = redis.call('get','online:v2:epoch')
                if not epoch or epoch ~= redis.call('get','online:v2:ready')
                  or epoch ~= redis.call('get','online:v3:verified') then return 0 end
                local key = 'online:users:'..ARGV[1]
                local deadline = redis.call('pexpiretime',key)
                if deadline <= 0 then return 0 end
                local user = 'u:'..string.match(redis.call('get',key),'"userId"%s*:%s*"?%s*(%d+)')
                if tonumber(redis.call('zscore','online:deadline:'..user,ARGV[1])) ~= deadline then return 0 end
                for _,scope in ipairs({'global','tenant:0'}) do
                  local group = 'online:v2:'..epoch..':'..scope
                  if tonumber(redis.call('zscore',group,user) or 0) < deadline then return 0 end
                  local found = false
                  for _,member in ipairs(redis.call('zrangebyscore',group..':'..user,deadline,deadline)) do
                    if string.sub(member,-#ARGV[1]-1) == '|'..ARGV[1] then found = true end
                  end
                  if not found then return 0 end
                end
                return 1
                """, jti)).isEqualTo("1"));
        assertThat(deadline(mono, previous)).isEqualTo(previousDeadline);
        send(HTTP, authorized(gateway, "/system/roles", previous), 200);
        var page = json(send(HTTP, authorized(gateway, MONITOR, current), 200));
        assertThat(page.path("users").valueStream().anyMatch(u -> jti.equals(u.path("tokenId").asString()))).isTrue();
        send(HTTP, authorized(gateway, MONITOR + "/" + jti, current).DELETE(), 204);
        send(HTTP, authorized(gateway, "/system/roles", previous), 401);
        send(HTTP, authorized(gateway, "/system/roles", current), 200);
        var after = json(send(HTTP, authorized(gateway, MONITOR, current), 200));
        assertThat(after.path("totalCount").asLong()).isEqualTo(page.path("totalCount").asLong());
        assertThat(after.path("users").valueStream().noneMatch(u -> jti.equals(u.path("tokenId").asString()))).isTrue();
        System.out.println("U08 oldWriterStopped=true restoredScopes=2 deadlineMatched=true revoked=401 survivor=200");
    }

    static void verifyRepair(MonolithServices mono, String token) throws Exception {
        var uri = mono.managementEndpoints().getFirst().resolve("/actuator/prometheus");
        String generation = redis(mono, "return redis.call('get','online:v2:ready')", "");
        String path = "online:v2:" + generation + ":tenant:0";
        assertThat(redis(mono, "return redis.call('del',ARGV[1])", path)).isEqualTo("1");
        // 不请求在线接口，等待真实定时抽查发现缺键并自动完成换代。
        await().atMost(Duration.ofSeconds(65)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            String body = send(HTTP, java.net.http.HttpRequest.newBuilder(uri), 200).body();
            assertThat(body).contains("eagle_online_revocation_pending", "eagle_online_revocation_exhausted",
                    "eagle_online_repair_failures_total");
            assertThat(LocalCapacityProbe.metric(body, "eagle_online_index_inconsistencies")).isOne();
            assertThat(redis(mono, """
                    local epoch = redis.call('get','online:v2:ready')
                    if not epoch or epoch == ARGV[1] then return 0 end
                    return redis.call('exists','online:v2:'..epoch..':tenant:0')
                    """, generation)).isEqualTo("1");
        });
        var page = json(send(HTTP, authorized(mono.gateway(), MONITOR, token), 200));
        assertThat(page.path("totalCount").asLong()).isPositive();
        System.out.println("U08 sampledDamage=1 metrics=4 rebuilt=true");
    }

    private static String redis(MonolithServices mono, String script, String arg) throws Exception {
        var result = mono.cache().execInContainer("redis-cli", "--no-auth-warning", "-a", mono.cachePassword(),
                "--raw", "EVAL", script, "0", arg);
        assertThat(result.getExitCode()).isZero();
        return result.getStdout().strip();
    }

    private PreviousSessionProbe() {
    }
}
