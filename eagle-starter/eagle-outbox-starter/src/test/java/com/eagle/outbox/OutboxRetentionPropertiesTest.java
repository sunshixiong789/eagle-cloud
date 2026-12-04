package com.eagle.outbox;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("OutboxRetentionProperties 校验")
class OutboxRetentionPropertiesTest {

    @Test
    @DisplayName("保留期、批量和调度间隔均为正数时构造成功")
    void shouldAcceptPositiveConfiguration() {
        var props = new OutboxRetentionProperties(Duration.ofDays(7), 500, Duration.ofSeconds(30));

        assertThat(props.completedAge()).isEqualTo(Duration.ofDays(7));
        assertThat(props.batchSize()).isEqualTo(500);
        assertThat(props.interval()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    @DisplayName("保留期为空或非正数时抛出 IllegalArgumentException")
    void shouldRejectInvalidCompletedAge() {
        assertThatThrownBy(() -> new OutboxRetentionProperties(null, 100, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxRetentionProperties(Duration.ZERO, 100, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxRetentionProperties(Duration.ofSeconds(-1), 100, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("批量小于 1 或间隔为空/非正数时抛出 IllegalArgumentException")
    void shouldRejectInvalidBatchSizeOrInterval() {
        assertThatThrownBy(() -> new OutboxRetentionProperties(Duration.ofDays(1), 0, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxRetentionProperties(Duration.ofDays(1), 100, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxRetentionProperties(Duration.ofDays(1), 100, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
