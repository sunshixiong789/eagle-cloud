package com.eagle.monolith.bridge;

import com.eagle.auth.core.application.service.AccountQueryApplicationService;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.port.AccountBlacklistPort;
import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort.ServiceStatusSnapshot;
import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("单体进程内桥接适配器")
class LocalBridgeAdaptersTest {

    @Test
    @DisplayName("LocalAuthorizationAdapter 委托本地查询服务并转换角色码")
    void shouldDelegateAuthorizationQueriesLocally() {
        AuthorizationQueryApplicationService service = mock(AuthorizationQueryApplicationService.class);
        when(service.findByAccountId(10L))
                .thenReturn(Optional.of(new AuthorizationResult("张三", "avatar.png", Set.of("admin", "user"))));
        when(service.findByAccountId(99L)).thenReturn(Optional.empty());

        LocalAuthorizationAdapter adapter = new LocalAuthorizationAdapter(service);

        Optional<AuthorizationInfo> found = adapter.findAuthorizationInfo(10L);
        assertThat(found).isPresent();
        assertThat(found.get().name()).isEqualTo("张三");
        assertThat(found.get().avatar()).isEqualTo("avatar.png");
        assertThat(found.get().roleCodes()).containsExactlyInAnyOrder("admin", "user");
        assertThat(adapter.findAuthorizationInfo(99L)).isEmpty();
    }

    @Test
    @DisplayName("LocalAccountQueryAdapter 覆盖账号查询、在线状态与黑名单映射")
    void shouldDelegateAccountQueriesLocally() {
        AccountQueryApplicationService queryService = mock(AccountQueryApplicationService.class);
        OnlineUserPort onlineUserPort = mock(OnlineUserPort.class);
        AccountBlacklistPort blacklistPort = mock(AccountBlacklistPort.class);

        Account account = Account.create("alice", "encoded", "13800000000", null);
        ReflectionTestUtils.setField(account, "id", 7L);

        when(queryService.getByUsername("alice")).thenReturn(account);
        when(queryService.listByIdsSorted(Set.of(7L))).thenReturn(List.of(account));
        when(queryService.countNonAdminAccounts()).thenReturn(12L);
        when(onlineUserPort.listJtisByAccount(7L)).thenReturn(List.of("jti-1"));
        when(onlineUserPort.listJtisByAccount(8L)).thenReturn(List.of());
        when(onlineUserPort.findOnlineAccountIds(Set.of(7L, 8L))).thenReturn(Set.of(7L));
        when(blacklistPort.findAccountBlacklist(7L))
                .thenReturn(Optional.of(new AccountBlacklistInfo(100L, "7")));
        when(blacklistPort.findAccountBlacklists(Set.of(7L, 8L)))
                .thenReturn(List.of(
                        new AccountBlacklistInfo(100L, "7"),
                        new AccountBlacklistInfo(101L, "not-a-number")));

        LocalAccountQueryAdapter adapter = new LocalAccountQueryAdapter(queryService, onlineUserPort, blacklistPort);

        AccountSnapshot byUsername = adapter.findByUsername("alice");
        assertThat(byUsername).isEqualTo(new AccountSnapshot(7L, "alice", "13800000000"));
        assertThat(adapter.findAccounts(Set.of())).isEmpty();
        assertThat(adapter.findAccounts(Set.of(7L))).containsExactly(byUsername);
        assertThat(adapter.countAccounts()).isEqualTo(12L);
        assertThat(adapter.isOnline(7L)).isTrue();
        assertThat(adapter.isOnline(8L)).isFalse();
        assertThat(adapter.findOnlineAccountIds(Set.of())).isEmpty();
        assertThat(adapter.findOnlineAccountIds(Set.of(7L, 8L))).containsExactly(7L);
        assertThat(adapter.findBlacklist(7L))
                .contains(new AccountBlacklistSnapshot(100L, "7"));
        Map<Long, AccountBlacklistSnapshot> blacklists = adapter.findBlacklists(Set.of(7L, 8L));
        assertThat(blacklists).containsOnlyKeys(7L);
        assertThat(adapter.findBlacklists(Set.of())).isEmpty();
    }

    @Test
    @DisplayName("LocalOnlineSessionAdapter 映射在线会话并委托强退")
    void shouldDelegateOnlineSessionsLocally() {
        OnlineUserPort onlineUserPort = mock(OnlineUserPort.class);
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 10, 0);
        when(onlineUserPort.listOnlineUsers()).thenReturn(List.of(
                new OnlineUserInfo("jti-1", 7L, "alice", "127.0.0.1", now, now, "Chrome", "macOS", 3600L)));

        LocalOnlineSessionAdapter adapter = new LocalOnlineSessionAdapter(onlineUserPort);

        List<OnlineUserSnapshot> sessions = adapter.listOnlineUsers();
        assertThat(sessions).hasSize(1);
        assertThat(sessions.getFirst().tokenId()).isEqualTo("jti-1");
        assertThat(sessions.getFirst().userId()).isEqualTo(7L);

        adapter.forceLogout("jti-1");
        verify(onlineUserPort).forceLogout("jti-1");
    }

    @Test
    @DisplayName("LocalRuntimeProbeAdapter 从本地 HealthEndpoint 与 MeterRegistry 采集运行时快照")
    @SuppressWarnings("unchecked")
    void shouldProbeLocalRuntimeWithoutConsul() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.application.name", "eagle-monolith")
                .withProperty("server.port", "8080");

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        Gauge.builder("system.cpu.usage", () -> 0.25).register(meterRegistry);
        Gauge.builder("jvm.memory.used", () -> 1000.0).tag("area", "heap").register(meterRegistry);
        Gauge.builder("jvm.memory.used", () -> 500.0).tag("area", "nonheap").register(meterRegistry);
        Gauge.builder("jvm.memory.max", () -> 4000.0).tag("area", "heap").register(meterRegistry);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        HealthContributorRegistryAutoConfiguration.class,
                        HealthEndpointAutoConfiguration.class))
                .withBean("appHealthIndicator", HealthIndicator.class, () -> () -> Health.up().build())
                .run(ctx -> {
                    HealthEndpoint healthEndpoint = ctx.getBean(HealthEndpoint.class);

                    ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meterProvider = mock(ObjectProvider.class);
                    when(meterProvider.getIfAvailable()).thenReturn(meterRegistry);
                    ObjectProvider<HealthEndpoint> healthProvider = mock(ObjectProvider.class);
                    when(healthProvider.getIfAvailable()).thenReturn(healthEndpoint);

                    LocalRuntimeProbeAdapter adapter = new LocalRuntimeProbeAdapter(env, meterProvider, healthProvider);
                    List<ServiceStatusSnapshot> services = adapter.listServices();

                    assertThat(services).hasSize(1);
                    ServiceStatusSnapshot snapshot = services.getFirst();
                    assertThat(snapshot.serviceId()).isEqualTo("eagle-monolith");
                    assertThat(snapshot.status()).isEqualTo("UP");
                    assertThat(snapshot.healthStatus()).isEqualTo("UP");
                    assertThat(snapshot.healthyCount()).isEqualTo(1);
                    assertThat(snapshot.instances()).hasSize(1);
                    assertThat(snapshot.instances().getFirst().port()).isEqualTo(8080);
                    assertThat(snapshot.cpuUsage()).isEqualTo(0.25);
                    assertThat(snapshot.memUsed()).isEqualTo(1500L);
                    assertThat(snapshot.memMax()).isEqualTo(4000L);
                });
    }
}
