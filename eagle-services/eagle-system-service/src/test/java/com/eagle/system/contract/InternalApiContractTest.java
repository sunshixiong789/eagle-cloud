package com.eagle.system.contract;

import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.infrastructure.remote.AuthOnlineUserClient;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.infrastructure.remote.AccountBatchRequest;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountBlacklistClient;
import com.eagle.system.userrole.infrastructure.remote.AuthAccountClient;
import com.eagle.system.userrole.infrastructure.remote.AuthUserOnlineClient;
import com.eagle.system.userrole.interfaces.controller.internal.AuthorizationInternalController;
import com.eagle.system.userrole.interfaces.controller.internal.UserInternalController;
import com.eagle.system.userrole.interfaces.dto.response.AuthorizationView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.service.annotation.HttpExchange;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code /internal/**} 同步 HTTP 内部接口契约测试（system-service 侧）。
 *
 * <p>验证 AuthorizationView 输出、Account/OnlineUser/Blacklist 消费方 DTO 反序列化兼容性，
 * 以及内部 Controller 与 {@code @HttpExchange} 客户端路径前缀对齐。
 */
@DisplayName("内部 HTTP API 契约（system-service）")
class InternalApiContractTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @Test
    @DisplayName("租户在线批查使用独立路径和必填租户参数")
    void shouldRequireTenantWhenQueryingScopedOnlineAccounts() throws Exception {
        var method = AuthUserOnlineClient.class.getMethod(
                "findTenantOnlineAccountIds", String.class, AccountBatchRequest.class);
        assertThat(method.getAnnotation(org.springframework.web.service.annotation.PostExchange.class).value())
                .isEqualTo("/tenant-account-ids");
        var tenant = method.getParameters()[0].getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertThat(tenant.required()).isTrue();
        assertThat(method.getParameters()[0].getName()).isEqualTo("tenant");
    }

    @Test
    @DisplayName("Provider: AuthorizationView 序列化与契约样例一致")
    void authorizationViewMatchesContract() throws IOException {
        var view = new AuthorizationView("Alice", "https://cdn/a.png", Set.of("admin"));
        assertMatchesContract(view, "system-authorization-view.json");
        assertMatchesContract(new AuthorizationView("Alice", "https://cdn/a.png", Set.of("admin"), "t-alpha"),
                "system-authorization-tenant-view.json");
    }

    @Test
    @DisplayName("黑名单批查发送账号集合并完整读取命中数组")
    void shouldReadMatchesWhenLookingUpBlacklistBatch() throws Exception {
        var method = AuthAccountBlacklistClient.class.getMethod("findBatchByAccountIds",
                AccountBatchRequest.class);
        assertThat(method.getReturnType()).isEqualTo(List.class);
        var response = (java.lang.reflect.ParameterizedType) method.getGenericReturnType();
        assertThat(response.getActualTypeArguments()).containsExactly(AccountBlacklistSnapshot.class);
        var request = new AccountBatchRequest(new LinkedHashSet<>(List.of(1001L, 1002L)));
        assertMatchesContract(request, "auth-account-blacklist-batch-request.json");
        assertThat(readContract("auth-account-blacklist-batch-response.json", AccountBlacklistSnapshot[].class))
                .containsExactly(new AccountBlacklistSnapshot(10L, "1001"));
    }

    @Test
    @DisplayName("Consumer: AccountSnapshot 可反序列化 auth-service 快照契约并忽略新增字段")
    void accountSnapshotReadsContract() throws IOException {
        AccountSnapshot snapshot = readContract("auth-account-snapshot.json", AccountSnapshot.class);
        assertThat(snapshot.accountId()).isEqualTo(1001L);
        assertThat(snapshot.username()).isEqualTo("alice");
        assertThat(snapshot.phone()).isEqualTo("13800001234");
    }

    @Test
    @DisplayName("Consumer: AccountBatchRequest 序列化与请求契约一致")
    void accountBatchRequestMatchesContract() throws IOException {
        var request = new AccountBatchRequest(new LinkedHashSet<>(List.of(1001L, 1002L)));
        assertMatchesContract(request, "auth-account-batch-request.json");
    }

    @Test
    @DisplayName("Consumer: OnlineUserSnapshot 可完整反序列化 auth-service 在线用户契约")
    void onlineUserSnapshotReadsContract() throws IOException {
        OnlineUserSnapshot snapshot = readContract("auth-online-user.json", OnlineUserSnapshot.class);
        assertThat(snapshot.tokenId()).isEqualTo("jti-001");
        assertThat(snapshot.userId()).isEqualTo(1001L);
        assertThat(snapshot.username()).isEqualTo("alice");
        assertThat(snapshot.ip()).isEqualTo("127.0.0.1");
        assertThat(snapshot.loginTime()).isEqualTo(LocalDateTime.of(2026, 1, 1, 10, 0, 0));
        assertThat(snapshot.lastActiveTime()).isEqualTo(LocalDateTime.of(2026, 1, 1, 10, 5, 0));
        assertThat(snapshot.browser()).isEqualTo("Chrome");
        assertThat(snapshot.os()).isEqualTo("macOS");
        assertThat(snapshot.expiresIn()).isEqualTo(3600L);
        var page = readContract("auth-online-page.json", com.eagle.system.operations.domain.port.OnlineSessionPort.Page.class);
        assertThat(page.totalCount()).isEqualTo(2);
        assertThat(page.users()).containsExactly(snapshot);
    }

    @Test
    @DisplayName("Consumer: AccountBlacklistSnapshot 可完整反序列化 auth-service 黑名单契约")
    void accountBlacklistSnapshotReadsContract() throws IOException {
        AccountBlacklistSnapshot snapshot = readContract("auth-account-blacklist.json", AccountBlacklistSnapshot.class);
        assertThat(snapshot.id()).isEqualTo(10L);
        assertThat(snapshot.value()).isEqualTo("1001");
    }

    @Test
    @DisplayName("内部控制器与远端客户端路径前缀遵循 /internal/** 契约")
    void internalPathsAlignWithContract() {
        assertThat(AuthorizationInternalController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/internal/authorization");
        assertThat(UserInternalController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/internal/users");
        assertThat(AuthAccountClient.class.getAnnotation(HttpExchange.class).value())
                .isEqualTo("/internal/accounts");
        assertThat(AuthOnlineUserClient.class.getAnnotation(HttpExchange.class).value())
                .isEqualTo("/internal/online-users");
        assertThat(AuthUserOnlineClient.class.getAnnotation(HttpExchange.class).value())
                .isEqualTo("/internal/online-users");
        assertThat(AuthAccountBlacklistClient.class.getAnnotation(HttpExchange.class).value())
                .isEqualTo("/internal/account-blacklist");
    }

    private <T> T readContract(String fileName, Class<T> type) throws IOException {
        try (var stream = getClass().getResourceAsStream("/internal-contracts/" + fileName)) {
            assertThat(stream).as("契约样例 %s", fileName).isNotNull();
            return MAPPER.readValue(stream, type);
        }
    }

    private void assertMatchesContract(Object payload, String fileName) throws IOException {
        try (var stream = getClass().getResourceAsStream("/internal-contracts/" + fileName)) {
            assertThat(stream).as("契约样例 %s", fileName).isNotNull();
            JsonNode actual = MAPPER.readTree(MAPPER.writeValueAsString(payload));
            JsonNode expected = MAPPER.readTree(stream);
            assertThat(actual).isEqualTo(expected);
        }
    }
}
