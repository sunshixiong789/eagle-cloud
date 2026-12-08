package com.eagle.audit;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.audit.application.AuditLogApplicationService;
import com.eagle.audit.aspect.AuditLogAspect;
import com.eagle.audit.context.AuditLogUserProvider;
import com.eagle.audit.event.AuditLogEvent;
import com.eagle.audit.interfaces.dto.AuditLogQueryRequest;
import com.eagle.audit.interfaces.dto.AuditLogResponse;
import com.eagle.audit.model.AuditLogEntry;
import com.eagle.audit.model.AuditLogRecord;
import com.eagle.audit.properties.AuditLogProperties;
import com.eagle.audit.repository.AuditLogRepository;
import com.eagle.audit.repository.AuditLogSpecification;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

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
@DisplayName("审计日志多租户隔离")
class TenantAuditLogTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 10, 0);

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
        SecurityContextHolder.clearContext();
    }

    private static void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);
    }

    private static void disableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);
    }

    @Nested
    @DisplayName("AuditLogAspect 租户上下文采集")
    class AspectCapture {

        @Test
        @DisplayName("多租户开启且上下文绑定 t1 时，填充 entry.tenantId 为 t1")
        void shouldPopulateTenantIdWhenEnabledAndBound() throws Throwable {
            enableMultiTenancy();
            TenantContextHolder.setTenantId("t1");

            AuditLogEntry entry = invokeAspect();
            assertThat(entry.getTenantId()).isEqualTo("t1");
        }

        @Test
        @DisplayName("多租户开启但上下文未绑定时，填充默认租户 0")
        void shouldFallbackToDefaultTenantWhenEnabledAndUnbound() throws Throwable {
            enableMultiTenancy();
            TenantContextHolder.clear();

            AuditLogEntry entry = invokeAspect();
            assertThat(entry.getTenantId()).isEqualTo("0");
        }

        @Test
        @DisplayName("多租户关闭时即使线程绑定 t1 仍填充默认租户 0")
        void shouldFallbackToDefaultTenantWhenDisabled() throws Throwable {
            disableMultiTenancy();
            TenantContextHolder.setTenantId("t1");

            AuditLogEntry entry = invokeAspect();
            assertThat(entry.getTenantId()).isEqualTo("0");
        }

        private AuditLogEntry invokeAspect() throws Throwable {
            ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
            AuditLogUserProvider userProvider = mock(AuditLogUserProvider.class);
            AuditLogAspect aspect = new AuditLogAspect(
                    new AuditLogProperties(), publisher, JsonMapper.builder().build(), userProvider);
            ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
            when(joinPoint.proceed()).thenReturn("ok");

            AuditLog annotation = SampleTarget.class.getMethod("execute").getAnnotation(AuditLog.class);
            aspect.around(joinPoint, annotation);

            ArgumentCaptor<AuditLogEvent> captor = ArgumentCaptor.forClass(AuditLogEvent.class);
            verify(publisher).publishEvent(captor.capture());
            return captor.getValue().getEntry();
        }
    }

    @Nested
    @DisplayName("实体与 DTO 转换")
    class RecordAndDtoMapping {

        @Test
        @DisplayName("AuditLogRecord.from 保留非空 tenantId 并映射到 AuditLogResponse")
        void shouldPreserveTenantIdInRecordAndResponse() {
            AuditLogEntry entry = AuditLogEntry.builder()
                    .tenantId("t1")
                    .module("tenant")
                    .action("create")
                    .success(true)
                    .occurredAt(NOW)
                    .build();

            AuditLogRecord record = AuditLogRecord.from(entry, "system-service");
            assertThat(record.getTenantId()).isEqualTo("t1");

            AuditLogResponse response = AuditLogResponse.from(record);
            assertThat(response.tenantId()).isEqualTo("t1");
        }

        @Test
        @DisplayName("AuditLogRecord.from 在 entry.tenantId 为空时回退默认租户")
        void shouldDefaultTenantIdInRecordFromWhenBlank() {
            AuditLogEntry entry = AuditLogEntry.builder()
                    .tenantId(" ")
                    .module("tenant")
                    .action("create")
                    .success(true)
                    .occurredAt(NOW)
                    .build();

            AuditLogRecord record = AuditLogRecord.from(entry, "system-service");
            assertThat(record.getTenantId()).isEqualTo("0");
        }
    }

    @Nested
    @DisplayName("AuditLogSpecification.tenantIdEquals")
    class SpecificationTests {

        @Mock
        Root<AuditLogRecord> root;
        @Mock
        CriteriaBuilder cb;
        @Mock
        Path<String> tenantIdPath;
        @Mock
        Predicate predicate;

        @Test
        @DisplayName("传入租户 ID 时构建等值谓词，空值忽略")
        void shouldBuildPredicateWhenTenantIdProvided() {
            when(root.<String>get("tenantId")).thenReturn(tenantIdPath);
            when(cb.equal(tenantIdPath, "t1")).thenReturn(predicate);

            assertThat(AuditLogSpecification.tenantIdEquals("t1").toPredicate(root, null, cb))
                    .isSameAs(predicate);
            assertThat(AuditLogSpecification.tenantIdEquals(null).toPredicate(root, null, cb))
                    .isNull();
            assertThat(AuditLogSpecification.tenantIdEquals(" ").toPredicate(root, null, cb))
                    .isNull();
        }
    }

    @Nested
    @DisplayName("AuditLogApplicationService 租户查询与详情隔离")
    class ApplicationServiceIsolation {

        @Mock
        AuditLogRepository repository;
        @Mock
        Root<AuditLogRecord> root;
        @Mock
        CriteriaBuilder cb;
        @Mock
        Path<String> tenantIdPath;
        @Captor
        ArgumentCaptor<Specification<AuditLogRecord>> specCaptor;

        @Test
        @DisplayName("多租户开启且普通 admin 绑定 t1 时，忽略请求的 t2 并强制限定 tenantId=t1")
        void shouldForceBoundTenantForNonSuperAdmin() {
            enableMultiTenancy();
            TenantContextHolder.setTenantId("t1");
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("alice", "pw", "ROLE_admin"));

            AuditLogApplicationService service = new AuditLogApplicationService(repository);
            AuditLogQueryRequest request = new AuditLogQueryRequest();
            request.setTenantId("t2");
            PageRequest pageable = PageRequest.of(0, 10);
            when(repository.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                    .thenReturn(Page.empty(pageable));
            when(root.<String>get("tenantId")).thenReturn(tenantIdPath);
            Predicate tenantPred = mock(Predicate.class);
            when(cb.equal(tenantIdPath, "t1")).thenReturn(tenantPred);

            service.query(request, pageable);

            verify(repository).findAll(specCaptor.capture(), eq(pageable));
            assertThat(specCaptor.getValue().toPredicate(root, null, cb)).isSameAs(tenantPred);
        }

        @Test
        @DisplayName("多租户开启且普通 admin 未绑定租户时，强制限定 UNBOUND_TENANT_ID")
        void shouldForceUnboundSentinelWhenNonSuperAdminUnbound() {
            enableMultiTenancy();
            TenantContextHolder.clear();
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("alice", "pw", "ROLE_admin"));

            AuditLogApplicationService service = new AuditLogApplicationService(repository);
            AuditLogQueryRequest request = new AuditLogQueryRequest();
            request.setTenantId("t1");
            PageRequest pageable = PageRequest.of(0, 10);
            when(repository.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                    .thenReturn(Page.empty(pageable));
            when(root.<String>get("tenantId")).thenReturn(tenantIdPath);
            Predicate unboundPred = mock(Predicate.class);
            when(cb.equal(tenantIdPath, TenantContextHolder.UNBOUND_TENANT_ID)).thenReturn(unboundPred);

            service.query(request, pageable);

            verify(repository).findAll(specCaptor.capture(), eq(pageable));
            assertThat(specCaptor.getValue().toPredicate(root, null, cb)).isSameAs(unboundPred);
        }

        @Test
        @DisplayName("多租户开启且 ROLE_super_admin 指定 t2 时按 t2 查询，未指定时跨租户查询")
        void shouldAllowSuperAdminToFilterOrQueryAcrossTenants() {
            enableMultiTenancy();
            TenantContextHolder.setTenantId("0");
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("root", "pw", "ROLE_super_admin"));

            AuditLogApplicationService service = new AuditLogApplicationService(repository);
            PageRequest pageable = PageRequest.of(0, 10);
            when(repository.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                    .thenReturn(Page.empty(pageable));

            AuditLogQueryRequest specificTenant = new AuditLogQueryRequest();
            specificTenant.setTenantId("t2");
            when(root.<String>get("tenantId")).thenReturn(tenantIdPath);
            Predicate t2Pred = mock(Predicate.class);
            when(cb.equal(tenantIdPath, "t2")).thenReturn(t2Pred);

            service.query(specificTenant, pageable);
            verify(repository).findAll(specCaptor.capture(), eq(pageable));
            assertThat(specCaptor.getValue().toPredicate(root, null, cb)).isSameAs(t2Pred);

            AuditLogQueryRequest crossTenant = new AuditLogQueryRequest();
            AuditLogRepository secondRepo = mock(AuditLogRepository.class);
            when(secondRepo.findAll(ArgumentMatchers.<Specification<AuditLogRecord>>any(), eq(pageable)))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));
            Root<AuditLogRecord> unusedRoot = mock(Root.class);
            CriteriaBuilder unusedCb = mock(CriteriaBuilder.class);

            new AuditLogApplicationService(secondRepo).query(crossTenant, pageable);
            ArgumentCaptor<Specification<AuditLogRecord>> crossCaptor = ArgumentCaptor.forClass(Specification.class);
            verify(secondRepo).findAll(crossCaptor.capture(), eq(pageable));
            assertThat(crossCaptor.getValue().toPredicate(unusedRoot, null, unusedCb)).isNull();
            verifyNoInteractions(unusedRoot, unusedCb);
        }

        @Test
        @DisplayName("getById 对非当前租户记录返回 empty（非 super_admin），super_admin 可跨租户查看")
        void shouldEnforceTenantIsolationOnGetById() {
            enableMultiTenancy();
            AuditLogRecord t2Record = AuditLogRecord.builder()
                    .id(10L)
                    .serviceId("auth-service")
                    .tenantId("t2")
                    .module("auth")
                    .action("login")
                    .success(true)
                    .occurredAt(NOW)
                    .build();
            AuditLogRecord t1Record = AuditLogRecord.builder()
                    .id(11L)
                    .serviceId("auth-service")
                    .tenantId("t1")
                    .module("auth")
                    .action("login")
                    .success(true)
                    .occurredAt(NOW)
                    .build();
            when(repository.findById(10L)).thenReturn(Optional.of(t2Record));
            when(repository.findById(11L)).thenReturn(Optional.of(t1Record));

            AuditLogApplicationService service = new AuditLogApplicationService(repository);

            TenantContextHolder.setTenantId("t1");
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("alice", "pw", "ROLE_admin"));
            assertThat(service.getById(10L)).isEmpty();
            assertThat(service.getById(11L)).hasValueSatisfying(resp -> assertThat(resp.tenantId()).isEqualTo("t1"));

            TenantContextHolder.clear();
            assertThat(service.getById(11L)).isEmpty();

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("root", "pw", "ROLE_super_admin"));
            assertThat(service.getById(10L)).hasValueSatisfying(resp -> assertThat(resp.tenantId()).isEqualTo("t2"));
        }
    }

    static class SampleTarget {

        @AuditLog(module = "租户", action = "创建", logArgs = false, logResult = false)
        public String execute() {
            return "ok";
        }
    }
}
