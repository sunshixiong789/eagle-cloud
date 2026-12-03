package com.eagle.gateway.config;

import com.eagle.gateway.config.GatewayDynamicGovernanceService.RateLimitOverride;
import com.eagle.gateway.config.GatewayRateLimitProperties.KeyDimension;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link GatewayDynamicGovernanceService} 单元测试。
 */
@DisplayName("GatewayDynamicGovernanceService")
class GatewayDynamicGovernanceServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private GatewayDynamicGovernanceService createService(GatewayGovernanceProperties props,
                                                        StringRedisTemplate redisTemplate) {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        if (redisTemplate != null) {
            bf.addBean("stringRedisTemplate", redisTemplate);
        }
        return new GatewayDynamicGovernanceService(props, bf.getBeanProvider(StringRedisTemplate.class), objectMapper);
    }

    @Test
    @DisplayName("支持静态与 Redis 动态黑名单（精确 IP 与网段前缀）并启用本地 Caffeine 缓存")
    @SuppressWarnings("unchecked")
    void matchesStaticAndCachedRedisBlacklist() {
        GatewayGovernanceProperties props = new GatewayGovernanceProperties();
        props.setCacheTtl(Duration.ofSeconds(30));
        props.setBlockedIps(List.of("198.51.100.7", "203.0.113."));

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(setOps.members(props.getBlockedIpsKey())).thenReturn(Set.of("192.0.2.99", "10.99."));

        GatewayDynamicGovernanceService service = createService(props, redisTemplate);

        assertThat(service.isIpBlocked("198.51.100.7")).isTrue();
        assertThat(service.isIpBlocked("203.0.113.42")).isTrue();
        assertThat(service.isIpBlocked("192.0.2.99")).isTrue();
        assertThat(service.isIpBlocked("10.99.1.5")).isTrue();
        assertThat(service.isIpBlocked("192.0.2.1")).isFalse();
        assertThat(service.isIpBlocked("unknown")).isFalse();
        assertThat(service.isIpBlocked(null)).isFalse();

        // 多次查询命中 Caffeine 缓存，仅访问一次 Redis
        verify(setOps, times(1)).members(props.getBlockedIpsKey());
    }

    @Test
    @DisplayName("解析 Redis Hash 动态限流覆盖并忽略畸形 JSON")
    @SuppressWarnings("unchecked")
    void parsesRateLimitOverridesAndIgnoresMalformedJson() {
        GatewayGovernanceProperties props = new GatewayGovernanceProperties();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(hashOps.entries(props.getRateLimitOverridesKey())).thenReturn(Map.of(
                "login", "{\"capacity\":5,\"refillRate\":1.0,\"dimension\":\"USER\"}",
                "broken", "{not-json"));

        GatewayDynamicGovernanceService service = createService(props, redisTemplate);

        RateLimitOverride login = service.findRateLimitOverride("login");
        assertThat(login).isNotNull();
        assertThat(login.capacity()).isEqualTo(5);
        assertThat(login.refillRate()).isEqualTo(1.0);
        assertThat(login.dimension()).isEqualTo(KeyDimension.USER);
        assertThat(service.findRateLimitOverride("broken")).isNull();
        assertThat(service.findRateLimitOverride("missing")).isNull();
    }

    @Test
    @DisplayName("Redis 异常或关闭时自动 Fail-Open 放行")
    @SuppressWarnings("unchecked")
    void failsOpenOnRedisErrorsOrWhenDisabled() {
        GatewayGovernanceProperties props = new GatewayGovernanceProperties();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        HashOperations<String, Object, Object> hashOps = mock(HashOperations.class);
        when(redisTemplate.opsForSet()).thenReturn(setOps);
        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(setOps.members(props.getBlockedIpsKey())).thenThrow(new RedisConnectionFailureException("down"));
        when(hashOps.entries(props.getRateLimitOverridesKey())).thenThrow(new RedisConnectionFailureException("down"));

        GatewayDynamicGovernanceService service = createService(props, redisTemplate);
        assertThat(service.isIpBlocked("192.0.2.1")).isFalse();
        assertThat(service.findRateLimitOverride("login")).isNull();

        props.setRedisEnabled(false);
        GatewayDynamicGovernanceService disabled = createService(props, redisTemplate);
        assertThat(disabled.isIpBlocked("192.0.2.1")).isFalse();
        assertThat(disabled.findRateLimitOverride("login")).isNull();
    }
}
