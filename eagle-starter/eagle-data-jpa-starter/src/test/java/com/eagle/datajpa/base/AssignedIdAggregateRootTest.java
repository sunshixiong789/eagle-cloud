package com.eagle.datajpa.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("AssignedIdAggregateRoot")
class AssignedIdAggregateRootTest {

    static class TestOrder extends AssignedIdAggregateRoot<TestOrder> {

        protected TestOrder() {
        }

        private TestOrder(Long id) {
            super(id);
            registerEvent(new CreatedEvent(getId()));
        }

        static TestOrder create(Long id) {
            return new TestOrder(id);
        }

        Collection<Object> events() {
            return domainEvents();
        }
    }

    record CreatedEvent(Long orderId) {
    }

    @Test
    @DisplayName("构造时预分配 ID 后应判定为新建并可立即注册带 ID 领域事件")
    void shouldMarkNewAndAllowEventRegistrationWithId() {
        TestOrder order = TestOrder.create(123456789L);

        assertThat(order.getId()).isEqualTo(123456789L);
        assertThat(order.isNew()).isTrue();
        assertThat(order.events()).containsExactly(new CreatedEvent(123456789L));

        ReflectionTestUtils.setField(order, "version", 0L);
        assertThat(order.isNew()).isFalse();
    }

    @Test
    @DisplayName("非法或重复分配 ID 应抛出异常")
    void shouldRejectInvalidOrDuplicateIdAssignment() {
        assertThatThrownBy(() -> TestOrder.create(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TestOrder.create(0L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TestOrder.create(-10L))
                .isInstanceOf(IllegalArgumentException.class);

        TestOrder order = TestOrder.create(100L);
        assertThatThrownBy(() -> order.assignId(200L))
                .isInstanceOf(IllegalStateException.class);
    }
}
