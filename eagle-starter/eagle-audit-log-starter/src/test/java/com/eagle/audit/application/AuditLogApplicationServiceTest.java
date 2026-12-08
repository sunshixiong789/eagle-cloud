package com.eagle.audit.application;

import com.eagle.audit.interfaces.dto.AuditLogQueryRequest;
import com.eagle.audit.interfaces.dto.AuditLogResponse;
import com.eagle.audit.model.AuditLogRecord;
import com.eagle.audit.repository.AuditLogRepository;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("审计日志应用服务")
class AuditLogApplicationServiceTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 1, 1, 9, 0);
    private static final LocalDateTime END = START.plusHours(1);
    private static final AuditLogResponse RESPONSE = new AuditLogResponse(
            42L, "sample-service", "0", "17", "alice", "settings", "更新配置",
            "{\"name\":\"sample\"}", null, "192.0.2.1", "sample-client", 19L, false, "校验失败", START);

    @Mock
    AuditLogRepository repository;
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
    @Captor
    ArgumentCaptor<Specification<AuditLogRecord>> specification;

    @Test
    @DisplayName("分页查询联结全部筛选条件，并保留排序、总数和响应字段")
    void shouldCombineAllFiltersAndPreservePageWhenQueryHasCriteria() {
        var service = new AuditLogApplicationService(repository);
        var request = new AuditLogQueryRequest();
        request.setModule("settings");
        request.setAction("更新");
        request.setOperatorId("17");
        request.setOperatorName("ali");
        request.setSuccess(false);
        request.setStartTime(START);
        request.setEndTime(END);
        var pageable = PageRequest.of(1, 2, Sort.by(Sort.Direction.DESC, "occurredAt"));
        when(repository.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(record()), pageable, 7));
        when(root.<String>get("module")).thenReturn(module);
        when(root.<String>get("action")).thenReturn(action);
        when(root.<String>get("operatorId")).thenReturn(operatorId);
        when(root.<String>get("operatorName")).thenReturn(operatorName);
        when(root.<Boolean>get("success")).thenReturn(success);
        when(root.<LocalDateTime>get("occurredAt")).thenReturn(occurredAt);
        var moduleFilter = mock(Predicate.class);
        var actionFilter = mock(Predicate.class);
        var operatorIdFilter = mock(Predicate.class);
        var operatorNameFilter = mock(Predicate.class);
        var successFilter = mock(Predicate.class);
        var timeFilter = mock(Predicate.class);
        when(criteria.equal(module, "settings")).thenReturn(moduleFilter);
        when(criteria.like(action, "%更新%")).thenReturn(actionFilter);
        when(criteria.equal(operatorId, "17")).thenReturn(operatorIdFilter);
        when(criteria.like(operatorName, "%ali%")).thenReturn(operatorNameFilter);
        when(criteria.equal(success, false)).thenReturn(successFilter);
        when(criteria.between(occurredAt, START, END)).thenReturn(timeFilter);

        var byAction = conjunctionOf(moduleFilter, actionFilter);
        var byOperatorId = conjunctionOf(byAction, operatorIdFilter);
        var byOperatorName = conjunctionOf(byOperatorId, operatorNameFilter);
        var byOutcome = conjunctionOf(byOperatorName, successFilter);
        var combined = conjunctionOf(byOutcome, timeFilter);

        var page = service.query(request, pageable);

        assertThat(page.getContent()).containsExactly(RESPONSE);
        assertThat(page.getPageable()).isEqualTo(pageable);
        assertThat(page.getTotalElements()).isEqualTo(7);
        assertThat(page.getTotalPages()).isEqualTo(4);
        verify(repository).findAll(specification.capture(), eq(pageable));
        assertThat(specification.getValue().toPredicate(root, null, criteria)).isSameAs(combined);
    }

    @Test
    @DisplayName("空查询条件不产生谓词，空页仍保留分页信息")
    void shouldKeepEmptyPageWhenQueryHasNoFiltersAndNoMatches() {
        var service = new AuditLogApplicationService(repository);
        var pageable = PageRequest.of(0, 10);
        when(repository.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                .thenReturn(Page.empty(pageable));

        var page = service.query(new AuditLogQueryRequest(), pageable);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getPageable()).isEqualTo(pageable);
        verify(repository).findAll(specification.capture(), eq(pageable));
        assertThat(specification.getValue().toPredicate(root, null, criteria)).isNull();
        verifyNoInteractions(root, criteria);
    }

    @Test
    @DisplayName("详情查询映射实体，找不到记录时返回空结果")
    void shouldReturnOptionalResponseWhenLookingUpRecordById() {
        var service = new AuditLogApplicationService(repository);
        var successfulRecord = AuditLogRecord.builder()
                .id(42L)
                .serviceId("sample-service")
                .tenantId("0")
                .module("settings")
                .action("读取配置")
                .responseData("{\"present\":true}")
                .success(true)
                .occurredAt(START)
                .build();
        when(repository.findById(42L)).thenReturn(Optional.of(successfulRecord));
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThat(service.getById(42L)).hasValueSatisfying(response -> {
            assertThat(response.id()).isEqualTo(42L);
            assertThat(response.success()).isTrue();
            assertThat(response.responseData()).isEqualTo("{\"present\":true}");
            assertThat(response.errorMessage()).isNull();
        });
        assertThat(service.getById(99L)).isEmpty();
    }

    private Predicate conjunctionOf(Predicate left, Predicate right) {
        var conjunction = mock(Predicate.class);
        when(criteria.and(left, right)).thenReturn(conjunction);
        return conjunction;
    }

    private static AuditLogRecord record() {
        return AuditLogRecord.builder()
                .id(42L)
                .serviceId("sample-service")
                .tenantId("0")
                .operatorId("17")
                .operatorName("alice")
                .module("settings")
                .action("更新配置")
                .requestArgs("{\"name\":\"sample\"}")
                .clientIp("192.0.2.1")
                .userAgent("sample-client")
                .costMs(19L)
                .success(false)
                .errorMessage("校验失败")
                .occurredAt(START)
                .build();
    }
}
