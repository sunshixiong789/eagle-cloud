package com.eagle.smoke;

import java.net.URI;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 备份前走真实业务路径创建身份。还原后只复用邀请原文和事件标识，全部登录重新走 PKCE。 */
final class RestoredIdentityProbe {
    private static final String INVITES = "/system/api/tenant/invitations";
    private static final String ALPHA = "t-alpha";
    private static final String BETA = "t-beta";
    private static final String USER = "restore-member";
    private final long retired;
    private final long betaRole;
    private final String event;
    private final String active;
    private final String revoked;

    RestoredIdentityProbe(URI gate, String admin) throws Exception {
        long member = registerAndAwaitUser(gate, USER, "13911220001", "member@example.com");
        betaRole = findTenantRoleId(gate, admin, BETA, "user");
        join(gate, admin, member, ALPHA, findTenantRoleId(gate, admin, ALPHA, "admin"), true);
        join(gate, admin, member, BETA, betaRole, false);
        active = invite(gate, admin, false);
        revoked = invite(gate, admin, true);
        retired = registerAndAwaitUser(gate, "restore-retired", "13911220002", "retired@example.com");
        join(gate, admin, retired, BETA, betaRole, false);
        send(HTTP, authorized(gate, "/accounts/" + retired, admin).DELETE(), 204);
        await().atMost(Duration.ofSeconds(40)).untilAsserted(this::assertDeleted);
        try (var db = SERVICES.authDatabase(); var query = db.prepareStatement("""
                SELECT payload::jsonb #>> '{identity,eventId}' FROM outbox_record
                WHERE record_key=? AND handler_id='auth.account.registered' AND status='COMPLETED'
                """)) {
            query.setString(1, "account-" + retired);
            try (var row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                event = row.getString(1);
                assertThat(event).isNotBlank();
                assertThat(row.next()).isFalse();
            }
        }
    }

    private static void join(URI gate, String admin, long account, String tenant, long role, boolean owner)
            throws Exception {
        send(HTTP, postJson(authorized(gate, "/system/api/tenant/members", admin).header("X-Tenant-Id", tenant),
                Map.of("accountId", account, "roleIds", List.of(role), "owner", owner)), 201);
    }

    private String invite(URI gate, String admin, boolean revoke) throws Exception {
        var response = json(send(HTTP, postJson(authorized(gate, INVITES, admin).header("X-Tenant-Id", BETA),
                Map.of("roleId", betaRole)), 201));
        if (revoke) {
            send(HTTP, authorized(gate, INVITES + "/" + response.path("id").asLong(), admin)
                    .header("X-Tenant-Id", BETA).DELETE(), 204);
        }
        return response.path("token").asString();
    }

    void verify(URI gate) throws Exception {
        assertDeleted();
        redeliver();
        if (SERVICES instanceof ProductionServices cluster) {
            // RabbitMQ 发布完成与 System 消费提交分离，必须看到重启后的同一事件处理成功。
            await().atMost(Duration.ofSeconds(15)).until(() -> cluster.systemLogs().lines()
                    .anyMatch(line -> line.contains(event) && line.contains("事件处理成功")));
        }
        assertDeleted();
        String session = loginPkce(gate, USER, "Password#12345");
        String alpha = tenantRole(gate, session, ALPHA, "admin");
        tenantRole(gate, alpha, BETA, "user");
        String invited = "restore-invited";
        long account = registerAndAwaitUser(gate, invited, "13911220003", "invited@example.com");
        String fresh = loginPkce(gate, invited, "Password#12345");
        reject(gate, fresh, revoked);
        var accepted = json(send(HTTP, postJson(authorized(gate, INVITES + "/accept", fresh),
                Map.of("token", active)), 200));
        assertThat(accepted.path("tenantId").asString()).isEqualTo(BETA);
        assertThat(accepted.path("accountId").asLong()).isEqualTo(account);
        assertThat(accepted.path("roleIds").valueStream().map(n -> n.asLong())).containsExactly(betaRole);
        reject(gate, fresh, active);
        tenantRole(gate, loginPkce(gate, invited, "Password#12345"), BETA, "user");
        assertDeleted();
        System.out.println("V01_IDENTITY originalEvent=true consumerLock=true completed=true deleted=true "
                + "profiles=0 memberships=0 newSession=true alpha=admin beta=user revoked=41015 "
                + "accepted=200 reused=41015 newAccount=201 newMember=user");
    }

    private static void reject(URI gate, String session, String invitation) throws Exception {
        assertThat(json(send(HTTP, postJson(authorized(gate, INVITES + "/accept", session),
                Map.of("token", invitation)), 400)).path("errorCode").asInt()).isEqualTo(41015);
    }

    private static String tenantRole(URI gate, String session, String tenant, String role) throws Exception {
        String token = accessToken(switchTenant(gate, session, tenant));
        var claims = jwtPayload(token);
        assertThat(claims.path("tenant_id").asString()).isEqualTo(tenant);
        assertThat(claims.path("roles").valueStream().map(n -> n.asString())).containsExactly(role);
        return token;
    }

    private void assertDeleted() throws Exception {
        try (var db = SERVICES.systemDatabase(); var query = db.prepareStatement("""
                SELECT deleted, (SELECT count(*) FROM sys_user WHERE account_id=?),
                       (SELECT count(*) FROM sys_tenant_member WHERE account_id=?)
                FROM sys_account_lifecycle WHERE account_id=?
                """)) {
            for (int i = 1; i <= 3; i++) {
                query.setLong(i, retired);
            }
            try (var row = query.executeQuery()) {
                assertThat(row.next() && row.getBoolean(1)).isTrue();
                assertThat(row.getLong(2)).isZero();
                assertThat(row.getLong(3)).isZero();
            }
        }
    }

    private void redeliver() throws Exception {
        String delivery = UUID.randomUUID().toString();
        try (var db = SERVICES.systemDatabase(); var auth = SERVICES.authDatabase();
             var lock = db.prepareStatement("SELECT deleted FROM sys_account_lifecycle WHERE account_id=? FOR UPDATE");
             var replay = auth.prepareStatement("""
                     INSERT INTO outbox_record(id,status,record_key,record_type,payload,context,created_at,
                         next_retry_at,failure_count,partition_no,handler_id)
                     SELECT ?,'NEW',record_key,record_type,payload,context,now(),now(),0,partition_no,handler_id
                     FROM outbox_record WHERE record_key=? AND handler_id='auth.account.registered'
                         AND status='COMPLETED' AND payload::jsonb #>> '{identity,eventId}'=?
                     """)) {
            db.setAutoCommit(false);
            lock.setLong(1, retired);
            try (var row = lock.executeQuery()) {
                assertThat(row.next() && row.getBoolean(1)).isTrue();
            }
            // 仅更换传输记录 ID，沿用已还原的旧事件。观察消费方对唯一被锁终态行的等待，防止空跑误判。
            replay.setString(1, delivery);
            replay.setString(2, "account-" + retired);
            replay.setString(3, event);
            assertThat(replay.executeUpdate()).isOne();
            String consumer = awaitConsumer(db);
            db.commit();
            db.setAutoCommit(true);
            try (var transaction = db.prepareStatement("SELECT count(*) FROM pg_locks WHERE virtualtransaction=?");
                 var status = auth.prepareStatement("SELECT status, failure_count FROM outbox_record WHERE id=?")) {
                transaction.setString(1, consumer);
                status.setString(1, delivery);
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
                    try (var tx = transaction.executeQuery(); var row = status.executeQuery()) {
                        assertThat(tx.next() && tx.getInt(1) == 0).isTrue();
                        assertThat(row.next()).isTrue();
                        assertThat(row.getString(1)).isEqualTo("COMPLETED");
                        assertThat(row.getInt(2)).isZero();
                    }
                });
            }
        }
    }

    private static String awaitConsumer(Connection db) throws Exception {
        try (var query = db.prepareStatement("""
                SELECT virtualtransaction FROM pg_locks
                WHERE relation='sys_account_lifecycle'::regclass AND pg_backend_pid()=ANY(pg_blocking_pids(pid))
                LIMIT 1
                """)) {
            return await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(50)).until(() -> {
                try (var row = query.executeQuery()) {
                    return row.next() ? row.getString(1) : null;
                }
            }, java.util.Objects::nonNull);
        }
    }
}
