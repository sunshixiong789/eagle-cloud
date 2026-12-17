package com.eagle.common.util;

import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CacheLoadBudgetTest {
    @Test
    @DisplayName("并发满额拒绝回源，加载失败后归还名额")
    void shouldReleaseSlotWhenLoaderFails() {
        var budget = new CacheLoadBudget(1);
        assertThatThrownBy(() -> budget.load(() -> budget.load(() -> "unexpected")))
                .isInstanceOf(ServiceException.class);
        assertThat(budget.load(() -> "ok")).isEqualTo("ok");
        assertThatThrownBy(() -> new CacheLoadBudget(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
