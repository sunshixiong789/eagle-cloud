package com.eagle.system.base.infrastructure.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCache;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnapshotCacheConfigurationTest {
    @Test
    @DisplayName("仅快照允许降级，关键键读取和快照失效异常继续抛出")
    void shouldRejectErrorsWhenOperationIsNotSnapshotFill() {
        var handler = new SnapshotCacheConfiguration().errorHandler();
        var failure = new IllegalStateException("offline");
        var cache = new ConcurrentMapCache("DICT_TYPE");
        handler.handleCacheGetError(failure, cache, "v5");
        handler.handleCachePutError(failure, cache, "v5", "payload");
        assertThatThrownBy(() -> handler.handleCacheClearError(failure, cache)).isSameAs(failure);
        assertThatThrownBy(() -> handler.handleCacheGetError(failure, new ConcurrentMapCache("session"), "key"))
                .isSameAs(failure);
    }
}
