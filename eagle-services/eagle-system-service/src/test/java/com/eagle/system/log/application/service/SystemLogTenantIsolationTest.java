package com.eagle.system.log.application.service;

import com.eagle.audit.model.AuditLogEntry;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.log.application.event.AuthLoginMessage;
import com.eagle.system.log.domain.model.SysLog;
import com.eagle.system.log.domain.repository.LogRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SystemLogApplicationService 多租户事务上下文边界测试")
class SystemLogTenantIsolationTest {

    @Mock
    private LogRepository logRepository;
    @Mock
    private PlatformTransactionManager transactionManager;

    private SystemLogApplicationService recorder;

    @BeforeEach
    void setUp() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("spring.application.name", "eagle-system-service");
        recorder = new SystemLogApplicationService(logRepository, env, Optional.of(transactionManager));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @Test
    @DisplayName("开启多租户时，携带合法 tenantId 的登录事件在打开 REQUIRES_NEW 事务前绑定至目标租户")
    void shouldBindTargetTenantBeforeOpeningNewTransactionForLoginLog() {
        enableMultiTenancy();
        AtomicReference<String> tenantAtTxStart = new AtomicReference<>();
        AtomicReference<Integer> propagationAtTxStart = new AtomicReference<>();
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> {
            TransactionDefinition def = inv.getArgument(0);
            propagationAtTxStart.set(def.getPropagationBehavior());
            tenantAtTxStart.set(TenantContextHolder.getTenantId());
            return new SimpleTransactionStatus();
        });

        AuthLoginMessage event = new AuthLoginMessage();
        event.setAccountId(42L);
        event.setUsername("alice");
        event.setSuccess(true);
        event.setTenantId("t_acme");

        recorder.recordLogin(event);

        assertThat(propagationAtTxStart.get()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(tenantAtTxStart.get()).isEqualTo("t_acme");
        verify(logRepository).save(any(SysLog.class));
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("开启多租户时，登录失败或未绑定租户事件回落默认租户 0 落库，防止死信雪崩")
    void shouldFallbackToDefaultTenantWhenLoginEventHasNoTenantId() {
        enableMultiTenancy();
        AtomicReference<String> tenantAtTxStart = new AtomicReference<>();
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> {
            tenantAtTxStart.set(TenantContextHolder.getTenantId());
            return new SimpleTransactionStatus();
        });

        AuthLoginMessage failedLogin = new AuthLoginMessage();
        failedLogin.setUsername("unknown");
        failedLogin.setSuccess(false);
        failedLogin.setFailReason("Bad credentials");
        failedLogin.setTenantId(null);

        recorder.recordLogin(failedLogin);

        assertThat(tenantAtTxStart.get()).isEqualTo("0");
        verify(logRepository).save(any(SysLog.class));
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("审计操作日志优先按 AuditLogEntry.tenantId 绑定事务，非法租户值安全回落到 0")
    void shouldBindAuditEntryTenantAndFallbackWhenInvalid() {
        enableMultiTenancy();
        AtomicReference<String> tenantAtTxStart = new AtomicReference<>();
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> {
            tenantAtTxStart.set(TenantContextHolder.getTenantId());
            return new SimpleTransactionStatus();
        });

        AuditLogEntry validEntry = AuditLogEntry.builder()
                .tenantId("t_beta")
                .operatorId("100")
                .operatorName("bob")
                .module("角色管理")
                .action("创建角色")
                .success(true)
                .occurredAt(LocalDateTime.now())
                .build();
        recorder.recordAudit(validEntry);
        assertThat(tenantAtTxStart.get()).isEqualTo("t_beta");

        AuditLogEntry invalidEntry = AuditLogEntry.builder()
                .tenantId("__ROOT__")
                .operatorName("anon")
                .action("匿名审计")
                .success(true)
                .build();
        recorder.recordAudit(invalidEntry);
        assertThat(tenantAtTxStart.get()).isEqualTo("0");
    }
}
