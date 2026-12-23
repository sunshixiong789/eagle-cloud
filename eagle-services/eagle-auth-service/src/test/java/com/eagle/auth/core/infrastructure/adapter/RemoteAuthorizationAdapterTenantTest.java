package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.infrastructure.remote.SystemAuthorizationClient;
import com.eagle.auth.core.infrastructure.remote.dto.AuthorizationInfoDto;
import com.eagle.common.exception.ErrorCode;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.auth.core.infrastructure.security.TenantSelectionStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RemoteAuthorizationAdapter 多租户隔离与 403 不降级测试")
class RemoteAuthorizationAdapterTenantTest {

    private static final Long ACCOUNT_ID = 1001L;

    @Mock
    SystemAuthorizationClient client;
    @Mock
    TenantSelectionStore selections;
    @Mock
    StringRedisTemplate redisTemplate;
    @Mock
    ValueOperations<String, String> valueOps;
    @Spy
    ObjectMapper objectMapper = new ObjectMapper();
    RemoteAuthorizationAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new RemoteAuthorizationAdapter(client, redisTemplate, objectMapper, selections);
    }

    @Test
    @DisplayName("指定 tenantId 时按 {accountId}:t:{tenantId} 分桶缓存并返回 tenantId")
    void shouldCacheByAccountAndTenant() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(client.findByAccountId(ACCOUNT_ID, "t_acme"))
                .thenReturn(new AuthorizationInfoDto("张三", "a.png", Set.of("admin"), "t_acme"));

        Optional<AuthorizationInfo> info = adapter.findAuthorizationInfo(ACCOUNT_ID, "t_acme");

        assertThat(info).isPresent();
        assertThat(info.get().tenantId()).isEqualTo("t_acme");
        assertThat(info.get().roleCodes()).containsExactly("admin");
        verify(valueOps).set(eq("eagle:auth:authorization:1001:t:t_acme"), anyString(), eq(Duration.ofHours(24)));
    }

    @Test
    @DisplayName("404 仅清理对应租户分桶缓存键")
    void shouldEvictExactTenantCacheKeyOnNotFound() {
        when(client.findByAccountId(ACCOUNT_ID, "t_acme"))
                .thenThrow(new NotFoundException(stubCode(404), "missing"));

        assertThat(adapter.findAuthorizationInfo(ACCOUNT_ID, "t_acme")).isEmpty();
        verify(redisTemplate).delete("eagle:auth:authorization:1001:t:t_acme");
    }

    @Test
    @DisplayName("403 ForbiddenException 必须直接传播，严禁走缓存降级")
    void shouldPropagateForbiddenWithoutCacheFallback() {
        ForbiddenException forbidden = new ForbiddenException(stubCode(403), "tenant access denied");
        when(client.findByAccountId(ACCOUNT_ID, "t_acme")).thenThrow(forbidden);

        assertThatThrownBy(() -> adapter.findAuthorizationInfo(ACCOUNT_ID, "t_acme"))
                .isSameAs(forbidden);
        assertThatThrownBy(() -> adapter.findFromCache(ACCOUNT_ID, "t_acme", forbidden))
                .isSameAs(forbidden);
        verify(redisTemplate, never()).opsForValue();
    }

    private static ErrorCode stubCode(int code) {
        return () -> new ErrorCode.Meta(code, "test.err." + code, "test error");
    }
}
