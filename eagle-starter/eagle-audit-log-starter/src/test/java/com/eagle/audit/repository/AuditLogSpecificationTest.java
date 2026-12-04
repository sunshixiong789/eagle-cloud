package com.eagle.audit.repository;

import com.eagle.audit.model.AuditLogRecord;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("审计日志查询条件")
class AuditLogSpecificationTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime END = START.plusDays(1);

    @Mock
    Root<AuditLogRecord> root;
    @Mock
    CriteriaBuilder criteria;
    @Mock
    Path<String> module;
    @Mock
    Path<String> action;
    @Mock
    Path<String> operatorId;
    @Mock
    Path<String> operatorName;
    @Mock
    Path<Boolean> success;
    @Mock
    Path<LocalDateTime> occurredAt;
    @Mock
    Predicate predicate;

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    @DisplayName("忽略缺失或空白的文本筛选项")
    void shouldSkipTextPredicatesWhenFilterIsBlank(String value) {
        assertThat(AuditLogSpecification.moduleEquals(value).toPredicate(root, null, criteria)).isNull();
        assertThat(AuditLogSpecification.actionLike(value).toPredicate(root, null, criteria)).isNull();
        assertThat(AuditLogSpecification.operatorIdEquals(value).toPredicate(root, null, criteria)).isNull();
        assertThat(AuditLogSpecification.operatorNameLike(value).toPredicate(root, null, criteria)).isNull();
        verifyNoInteractions(root, criteria);
    }

    @Test
    @DisplayName("模块和操作者 ID 使用精确匹配")
    void shouldMatchExactlyWhenModuleOrOperatorIdIsGiven() {
        when(root.<String>get("module")).thenReturn(module);
        when(root.<String>get("operatorId")).thenReturn(operatorId);
        when(criteria.equal(module, "settings")).thenReturn(predicate);
        when(criteria.equal(operatorId, "42")).thenReturn(predicate);

        assertThat(AuditLogSpecification.moduleEquals("settings").toPredicate(root, null, criteria))
                .isSameAs(predicate);
        assertThat(AuditLogSpecification.operatorIdEquals("42").toPredicate(root, null, criteria))
                .isSameAs(predicate);
    }

    @Test
    @DisplayName("操作描述和操作者名称使用包含匹配")
    void shouldMatchSubstringWhenActionOrOperatorNameIsGiven() {
        when(root.<String>get("action")).thenReturn(action);
        when(root.<String>get("operatorName")).thenReturn(operatorName);
        when(criteria.like(action, "%更新%")).thenReturn(predicate);
        when(criteria.like(operatorName, "%alice%")).thenReturn(predicate);

        assertThat(AuditLogSpecification.actionLike("更新").toPredicate(root, null, criteria)).isSameAs(predicate);
        assertThat(AuditLogSpecification.operatorNameLike("alice").toPredicate(root, null, criteria)).isSameAs(predicate);
    }

    @Test
    @DisplayName("显式查询失败记录时保留 false 条件")
    void shouldMatchFailedRecordsWhenSuccessIsFalse() {
        when(root.<Boolean>get("success")).thenReturn(success);
        when(criteria.equal(success, false)).thenReturn(predicate);

        assertThat(AuditLogSpecification.successEquals(false).toPredicate(root, null, criteria)).isSameAs(predicate);
    }

    @Test
    @DisplayName("未指定执行结果和时间范围时略过这两项筛选")
    void shouldSkipOptionalPredicatesWhenFiltersAreAbsent() {
        assertThat(AuditLogSpecification.successEquals(null).toPredicate(root, null, criteria)).isNull();
        assertThat(AuditLogSpecification.occurredBetween(null, null).toPredicate(root, null, criteria)).isNull();
        verifyNoInteractions(root, criteria);
    }

    @Test
    @DisplayName("起止时间同时存在时匹配闭区间")
    void shouldUseInclusiveRangeWhenBothBoundsAreGiven() {
        when(root.<LocalDateTime>get("occurredAt")).thenReturn(occurredAt);
        when(criteria.between(occurredAt, START, END)).thenReturn(predicate);

        assertThat(AuditLogSpecification.occurredBetween(START, END).toPredicate(root, null, criteria))
                .isSameAs(predicate);
    }

    @Test
    @DisplayName("只有起始时间时包含起始时刻")
    void shouldIncludeLowerBoundWhenOnlyStartIsGiven() {
        when(root.<LocalDateTime>get("occurredAt")).thenReturn(occurredAt);
        when(criteria.greaterThanOrEqualTo(occurredAt, START)).thenReturn(predicate);

        assertThat(AuditLogSpecification.occurredBetween(START, null).toPredicate(root, null, criteria))
                .isSameAs(predicate);
    }

    @Test
    @DisplayName("只有截止时间时包含截止时刻")
    void shouldIncludeUpperBoundWhenOnlyEndIsGiven() {
        when(root.<LocalDateTime>get("occurredAt")).thenReturn(occurredAt);
        when(criteria.lessThanOrEqualTo(occurredAt, END)).thenReturn(predicate);

        assertThat(AuditLogSpecification.occurredBetween(null, END).toPredicate(root, null, criteria))
                .isSameAs(predicate);
    }
}
