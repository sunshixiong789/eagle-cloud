package com.eagle.auth.contract;

import com.eagle.auth.core.domain.port.AccountBlacklistInfo;
import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.dto.AuthorizationInfoDto;
import com.eagle.auth.core.interfaces.controller.internal.AccountBlacklistInternalController;
import com.eagle.auth.core.interfaces.controller.internal.AccountInternalController;
import com.eagle.auth.core.interfaces.controller.internal.OnlineUserInternalController;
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
 * {@code /internal/**} 同步 HTTP 内部接口契约测试（auth-service 侧）。
 *
 * <p>同时校验：
 * <ul>
 *   <li>作为提供方：对外返回的快照/请求 DTO 与 {@code docs/contracts/internal/*.json} 字段一致</li>
 *   <li>作为消费方：对 system-service 授权视图的 JSON 反序列化兼容性</li>
 *   <li>路径前缀：Controller {@code @RequestMapping} 与远端 {@code @HttpExchange} 前缀规范对齐</li>
 * </ul>
 */
@DisplayName("内部 HTTP API 契约（auth-service）")
class InternalApiContractTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().findAndAddModules().build();

    @Test
    @DisplayName("租户在线批查使用独立路径和必填租户参数")
    void shouldRequireTenantWhenQueryingScopedOnlineAccounts() throws Exception {
        var method = OnlineUserInternalController.class.getMethod(
                "findTenantOnlineAccountIds", String.class, OnlineUserInternalController.AccountBatchRequest.class);
        assertThat(method.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class).value())
                .containsExactly("/tenant-account-ids");
        var tenant = method.getParameters()[0].getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertThat(tenant.required()).isTrue();
        assertThat(method.getParameters()[0].getName()).isEqualTo("tenant");
        var batch = new OnlineUserInternalController.AccountBatchRequest(new LinkedHashSet<>(List.of(1001L, 1002L)));
        assertMatchesContract(batch, "auth-account-batch-request.json");
    }

    @Test
    @DisplayName("Provider: AccountSnapshot 序列化与契约样例一致")
    void accountSnapshotMatchesContract() throws IOException {
        var sample = new AccountInternalController.AccountSnapshot(1001L, "alice", "13800001234", false);
        assertMatchesContract(sample, "auth-account-snapshot.json");
    }

    @Test
    @DisplayName("Provider: AccountBatchRequest 序列化与契约样例一致")
    void accountBatchRequestMatchesContract() throws IOException {
        var request = new AccountInternalController.AccountBatchRequest(new LinkedHashSet<>(List.of(1001L, 1002L)));
        assertMatchesContract(request, "auth-account-batch-request.json");
    }

    @Test
    @DisplayName("Provider: OnlineUserInfo 序列化与契约样例一致")
    void onlineUserInfoMatchesContract() throws IOException {
        var info = new OnlineUserInfo(
                "jti-001",
                1001L,
                "alice",
                "127.0.0.1",
                LocalDateTime.of(2026, 1, 1, 10, 0, 0),
                LocalDateTime.of(2026, 1, 1, 10, 5, 0),
                "Chrome",
                "macOS",
                3600L);
        assertMatchesContract(info, "auth-online-user.json");
        assertMatchesContract(new com.eagle.auth.core.domain.port.OnlineUserPort.Page(2, java.util.List.of(info)),
                "auth-online-page.json");
    }

    @Test
    @DisplayName("Provider: AccountBlacklistInfo 序列化与契约样例一致")
    void accountBlacklistInfoMatchesContract() throws IOException {
        var info = new AccountBlacklistInfo(10L, "1001");
        assertMatchesContract(info, "auth-account-blacklist.json");
    }

    @Test
    @DisplayName("黑名单批查请求使用账号集合，响应返回命中数组")
    void shouldMatchContractWhenLookingUpBlacklistBatch() throws Exception {
        var method = AccountBlacklistInternalController.class.getMethod("findAccountBlacklists",
                AccountBlacklistInternalController.AccountBatchRequest.class);
        assertThat(method.getReturnType()).isEqualTo(List.class);
        var response = (java.lang.reflect.ParameterizedType) method.getGenericReturnType();
        assertThat(response.getActualTypeArguments()).containsExactly(AccountBlacklistInfo.class);
        var request = new AccountBlacklistInternalController.AccountBatchRequest(
                new LinkedHashSet<>(List.of(1001L, 1002L)));
        assertMatchesContract(request, "auth-account-blacklist-batch-request.json");
        assertMatchesContract(List.of(new AccountBlacklistInfo(10L, "1001")), "auth-account-blacklist-batch-response.json");
    }

    @Test
    @DisplayName("旧客户端省略租户，新客户端按声明传入可选租户")
    void shouldOmitTenantWhenCallingLegacyAuthorization() throws Exception {
        var client = org.mockito.Mockito.mock(SystemAuthorizationClient.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        client.findByAccountId(1001L);
        org.mockito.Mockito.verify(client).findByAccountId(1001L, null);
        var method = SystemAuthorizationClient.class.getMethod("findByAccountId", Long.class, String.class);
        var tenant = method.getParameters()[1].getAnnotation(org.springframework.web.bind.annotation.RequestParam.class);
        assertThat(tenant.value()).isEqualTo("tenantId");
        assertThat(tenant.required()).isFalse();
    }

    @Test
    @DisplayName("Consumer: AuthorizationInfoDto 可反序列化 system-service 授权契约且容忍未知字段")
    void authorizationInfoDtoReadsContractAndIgnoresUnknownFields() throws IOException {
        try (var stream = getClass().getResourceAsStream("/internal-contracts/system-authorization-view.json")) {
            assertThat(stream).isNotNull();
            AuthorizationInfoDto dto = MAPPER.readValue(stream, AuthorizationInfoDto.class);
            assertThat(dto.name()).isEqualTo("Alice");
            assertThat(dto.avatar()).isEqualTo("https://cdn/a.png");
            assertThat(dto.roleCodes()).containsExactly("admin");
            assertThat(dto.tenantId()).isNull();
        }
        try (var stream = getClass().getResourceAsStream("/internal-contracts/system-authorization-tenant-view.json")) {
            assertThat(stream).isNotNull();
            AuthorizationInfoDto dto = MAPPER.readValue(stream, AuthorizationInfoDto.class);
            assertThat(dto.tenantId()).isEqualTo("t-alpha");
            assertThat(dto.name()).isEqualTo("Alice");
            assertThat(dto.avatar()).isEqualTo("https://cdn/a.png");
            assertThat(dto.roleCodes()).containsExactly("admin");
        }

        AuthorizationInfoDto extended = MAPPER.readValue("""
                {
                  "name": "Alice",
                  "avatar": null,
                  "roleCodes": ["admin"],
                  "futureField": "ignored"
                }
                """, AuthorizationInfoDto.class);
        assertThat(extended.name()).isEqualTo("Alice");
        assertThat(extended.roleCodes()).isEqualTo(Set.of("admin"));
    }

    @Test
    @DisplayName("内部控制器与远端客户端路径前缀遵循 /internal/** 契约")
    void internalPathsAlignWithContract() {
        assertThat(AccountInternalController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/internal/accounts");
        assertThat(OnlineUserInternalController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/internal/online-users");
        assertThat(AccountBlacklistInternalController.class.getAnnotation(RequestMapping.class).value())
                .containsExactly("/internal/account-blacklist");
        assertThat(SystemAuthorizationClient.class.getAnnotation(HttpExchange.class).value())
                .isEqualTo("/internal/authorization");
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
