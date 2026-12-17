package com.eagle.system.file.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PendingFileUploadTest {
    @Test
    @DisplayName("恢复任务达到八次上限后不再认领且暂存内容仍可核验")
    void shouldRetainPayloadWhenRecoveryIsExhausted() {
        var now = LocalDateTime.now();
        var task = new PendingFileUpload(42L, new byte[]{1, 2}, now);
        for (int i = 1; i <= 8; i++) {
            task.deferRetryUntil(now.plusMinutes(i));
        }
        assertThatThrownBy(() -> task.deferRetryUntil(now)).isInstanceOf(IllegalStateException.class);
        assertThat(task.getRecoveryAttempts()).isEqualTo(8);
        assertThat(task.getPayload()).containsExactly(1, 2);
        assertThat(task.getRetryAt()).isEqualTo(now.plusMinutes(8));
    }
}
