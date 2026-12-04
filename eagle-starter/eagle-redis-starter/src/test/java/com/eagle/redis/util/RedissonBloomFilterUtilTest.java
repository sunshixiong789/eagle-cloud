package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RBloomFilter;
import org.redisson.api.RedissonClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Redisson 布隆过滤器")
class RedissonBloomFilterUtilTest {

    private static final String NAME = "sample:existing-ids";

    @Mock
    RedissonClient client;
    @Mock
    RBloomFilter<Long> filter;

    private RedissonBloomFilterUtil bloom;

    @BeforeEach
    void setUp() {
        when(client.<Long>getBloomFilter(NAME)).thenReturn(filter);
        bloom = new RedissonBloomFilterUtil(client);
    }

    @Test
    @DisplayName("首次初始化和重复初始化分别返回实际初始化结果")
    void shouldReturnWhetherInitializedWhenInitIsRepeated() {
        when(filter.tryInit(1_000L, 0.01)).thenReturn(true, false);

        assertThat(bloom.init(NAME, 1_000L, 0.01)).isTrue();
        assertThat(bloom.init(NAME, 1_000L, 0.01)).isFalse();
    }

    @Test
    @DisplayName("批量预热添加每个元素，空批次不会写入")
    void shouldAddEachValueWhenWarmingFilter() {
        bloom.addAll(NAME, List.<Long>of());
        verifyNoInteractions(filter);

        bloom.addAll(NAME, List.of(10L, 20L, 30L));

        var order = inOrder(filter);
        order.verify(filter).add(10L);
        order.verify(filter).add(20L);
        order.verify(filter).add(30L);
    }

    @Test
    @DisplayName("透传添加、查询和计数结果，并可删除过滤器")
    void shouldExposeFilterResultsWhenCheckingMembership() {
        when(filter.add(10L)).thenReturn(true, false);
        when(filter.contains(10L)).thenReturn(true);
        when(filter.contains(20L)).thenReturn(false);
        when(filter.count()).thenReturn(1L);

        assertThat(bloom.add(NAME, 10L)).isTrue();
        assertThat(bloom.add(NAME, 10L)).isFalse();
        assertThat(bloom.contains(NAME, 10L)).isTrue();
        assertThat(bloom.contains(NAME, 20L)).isFalse();
        assertThat(bloom.count(NAME)).isEqualTo(1L);
        bloom.delete(NAME);
        verify(filter).delete();
    }
}
