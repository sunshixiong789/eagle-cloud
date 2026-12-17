package com.eagle.system.tenant.application.service;

import com.eagle.system.tenant.application.support.TenantAvailabilityQueryImpl;
import com.eagle.system.tenant.query.TenantAvailabilityQuery;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantContextHolder;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import com.eagle.system.tenant.application.command.UpdateTenantCommand;
import com.eagle.system.tenant.application.command.UpdateTenantMemberRolesCommand;
import com.eagle.system.tenant.application.support.TenantMembershipCommandImpl;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.datajpa.config.JpaConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = TenantMemberConcurrencyTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:tenant_member_concurrency;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.datasource.hikari.maximum-pool-size=10",
                "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.show-sql=false",
                "spring.flyway.enabled=false",
                "spring.main.banner-mode=off",
                "logging.level.org.hibernate.SQL=OFF",
                "logging.level.org.hibernate.orm.jdbc.bind=OFF"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("租户成员配额与 Owner 规则真实事务并发验证")
class TenantMemberConcurrencyTest {

    @MockitoBean
    private TenantAccountLifecyclePort accountLifecycle;

    @MockitoBean
    private TenantRoleValidationPort roleValidation;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantMemberRepository tenantMemberRepository;

    @Autowired
    private TenantApplicationService tenantApplicationService;

    @Autowired
    private TenantMemberApplicationService tenantMemberApplicationService;

    @Autowired
    private TenantMembershipCommandImpl tenantMembershipCommand;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @MockitoBean
    private com.eagle.system.tenant.domain.port.InvitationRolePort ordinaryRole;

    @Autowired
    private TenantInvitationApplicationService invitations;

    @Test
    @DisplayName("并发接受同一邀请只有一个成功，满额回滚后链接仍可用")
    void shouldConsumeInvitationOnceWhenTwoAccountsCompete() throws Exception {
        String tenant = "invite";
        tenantRepository.save(Tenant.create(tenant, "测试", null, null, null, null, 1, null));
        var issued = invitations.issue(tenant, 17L);
        assertThat(issued.toString()).doesNotContain(issued.token());
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> acceptAfterBarrier(issued.token(), 101L, gate));
            var second = pool.submit(() -> acceptAfterBarrier(issued.token(), 102L, gate));
            assertThat(first.get(15, TimeUnit.SECONDS)).isNotEqualTo(second.get(15, TimeUnit.SECONDS));
        }
        var remaining = invitations.issue(tenant, 17L);
        assertThatThrownBy(() -> invitations.accept(remaining.token(), 103L)).isInstanceOf(DomainException.class);
        var accepted = tenantMemberRepository.findAll().getFirst();
        tenantMemberApplicationService.removeMember(tenant, accepted.getAccountId());
        var view = invitations.accept(remaining.token(), 103L);
        assertThat(view.owner()).isFalse();
        assertThat(view.roleIds()).containsExactly(17L);
        org.mockito.Mockito.verify(ordinaryRole, org.mockito.Mockito.atLeast(4)).requireOrdinaryRole(tenant, 17L);
    }

    @Test
    @DisplayName("过期后仅允许受控导出与延期，不能通过普通更新绕开续期")
    void shouldRequireRenewalWhenExportingExpiredTenant() {
        String id = "expired";
        var now = java.time.LocalDateTime.now();
        var tenant = Tenant.create(id, "测试", null, null, null, now.minusDays(1), 2, null);
        tenantRepository.save(tenant);
        assertThatThrownBy(() -> tenant.updateInfo("rename", null, null, null, now.plusDays(1), null))
                .isInstanceOf(ForbiddenException.class);
        assertThat(tenantApplicationService.exportMembers(id, org.springframework.data.domain.PageRequest.of(0, 10)))
                .isEmpty();
        assertThat(tenantApplicationService.renew(id, now.plusDays(5)).state()).isEqualTo("ACTIVE");
    }

    private boolean acceptAfterBarrier(String token, Long user, CyclicBarrier barrier) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            invitations.accept(token, user);
            return true;
        } catch (DomainException rejected) {
            assertThat(rejected.getErrorCode()).isEqualTo(TenantErrorCode.INVITATION_UNAVAILABLE);
            return false;
        }
    }

    @Test
    @DisplayName("已撤销、伪造和租户注销冻结的邀请一律拒绝")
    void shouldDenyAcceptanceWhenRevokedOrClosing() {
        String tenant = "cancel";
        tenantRepository.save(Tenant.create(tenant, "测试", null, null, null, null, 10, null));
        var revoked = invitations.issue(tenant, 17L);
        invitations.revoke(tenant, revoked.id());
        assertThatThrownBy(() -> invitations.accept(revoked.token(), 104L)).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> invitations.accept("unknown", 104L)).isInstanceOf(DomainException.class);
        var pending = invitations.issue(tenant, 17L);
        tenantApplicationService.transition(tenant, TenantApplicationService.Transition.REQUEST_CLOSURE);
        assertThat(tenantApplicationService.lifecycle(tenant).state()).isEqualTo("CLOSING");
        assertThatThrownBy(() -> invitations.accept(pending.token(), 104L)).isInstanceOf(ForbiddenException.class);
        tenantApplicationService.transition(tenant, TenantApplicationService.Transition.CANCEL_CLOSURE);
        assertThat(invitations.accept(pending.token(), 104L).owner()).isFalse();
    }

    @Autowired
    private TenantAvailabilityQuery availability;

    @Test
    @DisplayName("冻结与业务写入互斥，等待中的写入读取冻结后的状态，撤销后恢复")
    void shouldRejectWaitingWriterWhenClosureCommitsFirst() throws Exception {
        String id = "freeze-race";
        tenantRepository.save(Tenant.create(id, "测试", null, null, null, null, 2, null));
        var config = new TenantProperties();
        config.setEnabled(true);
        TenantRuntime.configureForTest(config);
        var ready = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var freeze = workers.submit(() -> transactionTemplate.executeWithoutResult(tx -> {
                tenantApplicationService.transition(id, TenantApplicationService.Transition.REQUEST_CLOSURE);
                ready.countDown();
                try {
                    assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                var waiting = new CountDownLatch(1);
                var write = workers.submit(() -> TenantContextHolder.runAsTenant(id, () -> {
                    assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> {
                        waiting.countDown();
                        availability.requireWritable();
                    })).isInstanceOf(ForbiddenException.class);
                }));
                assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> write.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown();
                freeze.get(5, TimeUnit.SECONDS);
                write.get(5, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            tenantApplicationService.transition(id, TenantApplicationService.Transition.CANCEL_CLOSURE);
            TenantContextHolder.runAsTenant(id, () -> {
                assertThatThrownBy(availability::requireWritable)
                        .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
                transactionTemplate.executeWithoutResult(tx -> availability.requireWritable());
                tenantApplicationService.suspendTenant(id);
                assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> availability.requireWritable()))
                        .isInstanceOf(ForbiddenException.class);
                tenantApplicationService.activateTenant(id);
                transactionTemplate.executeWithoutResult(tx -> tenantRepository.findByTenantIdForUpdate(id)
                        .orElseThrow().markDeleted());
                assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> availability.requireWritable()))
                        .isInstanceOf(ForbiddenException.class);
            });
        } finally {
            TenantRuntime.reset();
        }
    }

    @BeforeEach
    void setUp() {
        transactionTemplate = new TransactionTemplate(transactionManager);
        tenantMemberRepository.deleteAll();
        tenantRepository.deleteAll();
    }

    @Test
    @DisplayName("单租户自动同步与角色分配补建竞争最后名额，共用租户锁且满额仍可更新已有成员")
    void shouldSerializeDefaultMembershipWritersWhenOneSlotRemains() throws Exception {
        String tenantId = "0";
        tenantRepository.save(Tenant.create(tenantId, "默认租户", null, null, null, null, 1, null));
        CyclicBarrier start = new CyclicBarrier(3);
        List<Runnable> operations = List.of(
                () -> tenantMembershipCommand.syncDefaultTenantMembership(11L, Set.of(), false),
                () -> tenantMembershipCommand.assignMemberRoles(tenantId, 12L, Set.of()),
                () -> tenantMemberApplicationService.addMember(tenantId, new AddTenantMemberCommand(13L, Set.of(), false)));
        try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Runnable operation : operations) {
                results.add(executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        operation.run();
                        return true;
                    } catch (DomainException e) {
                        assertThat(e.getErrorCode()).isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);
                        return false;
                    }
                }));
            }
            int successes = 0;
            for (var result : results) {
                if (result.get(5, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isOne();
        }
        for (Runnable create : List.<Runnable>of(
                () -> tenantMembershipCommand.syncDefaultTenantMembership(21L, Set.of(), false),
                () -> tenantMembershipCommand.assignMemberRoles(tenantId, 22L, Set.of()))) {
            assertThatThrownBy(create::run).isInstanceOfSatisfying(DomainException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED));
        }
        var members = tenantMemberRepository.findAll();
        assertThat(members).hasSize(1);
        Long accountId = members.getFirst().getAccountId();
        tenantMembershipCommand.syncDefaultTenantMembership(accountId, Set.of(10L), true);
        tenantMembershipCommand.assignMemberRoles(tenantId, accountId, Set.of(20L));
        var updated = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(tenantId, accountId).orElseThrow();
        assertThat(updated.getRoleIds()).containsExactly(20L);
        assertThat(updated.isOwner()).isTrue();
    }

    @Test
    @DisplayName("默认租户尚未初始化时并发同步同一账号只创建一个租户和一条成员关系")
    void shouldInitializeDefaultTenantOnceWhenFirstMembershipsRace() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<Void> sync = () -> {
                start.await(5, TimeUnit.SECONDS);
                tenantMembershipCommand.syncDefaultTenantMembership(18L, Set.of(), false);
                return null;
            };
            for (var result : executor.invokeAll(List.of(sync, sync))) {
                result.get(5, TimeUnit.SECONDS);
            }
        }
        assertThat(tenantRepository.count()).isOne();
        assertThat(tenantMemberRepository.count()).isOne();
    }

    @Test
    @DisplayName("并发竞争最后一个成员名额：租户行锁串行化写入，恰好 1 个成功且不超配额")
    void shouldSerializeConcurrentAddMemberWhenCompetingForLastQuotaSlot() throws Exception {
        // 1. 显式持锁交错验证：事务 1 持租户行锁占满最后名额前，事务 2 必须被阻塞，释放后读到最新配额并失败
        String lockTenantId = "t_quota_lock";
        tenantRepository.save(Tenant.create(lockTenantId, "Quota Lock", null, null, null, null, 2, null));
        tenantMemberRepository.save(TenantMember.create(lockTenantId, 100L, true, Set.of()));

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            Future<?> holder = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                tenantRepository.findByTenantIdForUpdate(lockTenantId).orElseThrow();
                lockAcquired.countDown();
                awaitLatch(releaseLock);
                tenantMemberRepository.save(TenantMember.create(lockTenantId, 101L, false, Set.of()));
            }));

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> contender = executor.submit(() -> tenantMemberApplicationService.addMember(
                    lockTenantId, new AddTenantMemberCommand(102L, Set.of(), false)));

            // 事务 1 尚未提交释放租户锁，事务 2 应处于阻塞状态
            assertThatThrownBy(() -> contender.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseLock.countDown();
            holder.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> contender.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DomainException.class)
                    .cause()
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);

            assertThat(tenantMemberRepository.countByTenantIdAndStatus(lockTenantId, TenantMemberStatus.ACTIVE))
                    .isEqualTo(2L);

            // 2. 多轮多线程同时起跑竞争最后 1 个名额
            for (int round = 0; round < 6; round++) {
                String tenantId = "t_quota_race_" + round;
                tenantRepository.save(Tenant.create(tenantId, "Quota Race " + round, null, null, null, null, 2, null));
                tenantMemberRepository.save(TenantMember.create(tenantId, 1_000L + round * 10L, true, Set.of()));

                int competitors = 4;
                CyclicBarrier startBarrier = new CyclicBarrier(competitors);
                List<Callable<Outcome>> tasks = new ArrayList<>();
                for (int i = 0; i < competitors; i++) {
                    long accountId = 2_000L + round * 10L + i;
                    tasks.add(() -> {
                        startBarrier.await(5, TimeUnit.SECONDS);
                        try {
                            tenantMemberApplicationService.addMember(
                                    tenantId, new AddTenantMemberCommand(accountId, Set.of(), false));
                            return Outcome.SUCCESS;
                        } catch (DomainException ex) {
                            return ex.getErrorCode() == TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED
                                    ? Outcome.LIMIT_EXCEEDED
                                    : Outcome.OTHER_ERROR;
                        }
                    });
                }

                List<Future<Outcome>> futures = executor.invokeAll(tasks);
                AtomicInteger successes = new AtomicInteger();
                AtomicInteger limitRejected = new AtomicInteger();
                for (Future<Outcome> future : futures) {
                    Outcome outcome = future.get(5, TimeUnit.SECONDS);
                    if (outcome == Outcome.SUCCESS) {
                        successes.incrementAndGet();
                    } else if (outcome == Outcome.LIMIT_EXCEEDED) {
                        limitRejected.incrementAndGet();
                    }
                }

                assertThat(successes.get()).isEqualTo(1);
                assertThat(limitRejected.get()).isEqualTo(competitors - 1);
                assertThat(tenantMemberRepository.countByTenantIdAndStatus(tenantId, TenantMemberStatus.ACTIVE))
                        .isEqualTo(2L);
            }
        }
    }

    @Test
    @DisplayName("并发同时降级两名 Owner：租户行锁防止写偏斜，严格保留 1 名活跃 Owner")
    void shouldSerializeConcurrentOwnerDemotionWhenTwoActiveOwnersExist() throws Exception {
        // 1. 显式持锁交错验证
        String lockTenantId = "t_owner_lock";
        tenantRepository.save(Tenant.create(lockTenantId, "Owner Lock", null, null, null, null, null, null));
        tenantMemberRepository.save(TenantMember.create(lockTenantId, 10L, true, Set.of()));
        tenantMemberRepository.save(TenantMember.create(lockTenantId, 20L, true, Set.of()));

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> holder = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                tenantRepository.findByTenantIdForUpdate(lockTenantId).orElseThrow();
                lockAcquired.countDown();
                awaitLatch(releaseLock);
                TenantMember ownerA = tenantMemberRepository.findByTenantIdAndAccountId(lockTenantId, 10L)
                        .orElseThrow();
                ownerA.demoteOwner();
                tenantMemberRepository.save(ownerA);
            }));

            assertThat(lockAcquired.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> demoteOwnerB = executor.submit(() -> tenantMemberApplicationService.updateMemberRoles(
                    lockTenantId, 20L, new UpdateTenantMemberRolesCommand(Set.of(), false)));

            assertThatThrownBy(() -> demoteOwnerB.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseLock.countDown();
            holder.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> demoteOwnerB.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DomainException.class)
                    .cause()
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_LAST_OWNER_PROTECTED);

            assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                    lockTenantId, TenantMemberStatus.ACTIVE)).isEqualTo(1L);

            // 2. 多轮双线程同时降级两名 Owner
            for (int round = 0; round < 6; round++) {
                String tenantId = "t_owner_demote_race_" + round;
                long owner1 = 3_000L + round * 10L + 1;
                long owner2 = 3_000L + round * 10L + 2;
                tenantRepository.save(Tenant.create(tenantId, "Owner Race " + round, null, null, null, null, null, null));
                tenantMemberRepository.save(TenantMember.create(tenantId, owner1, true, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tenantId, owner2, true, Set.of()));

                CyclicBarrier startBarrier = new CyclicBarrier(2);
                Callable<Outcome> demote1 = () -> runOwnerAction(startBarrier, () ->
                        tenantMemberApplicationService.updateMemberRoles(
                                tenantId, owner1, new UpdateTenantMemberRolesCommand(Set.of(), false)));
                Callable<Outcome> demote2 = () -> runOwnerAction(startBarrier, () ->
                        tenantMemberApplicationService.updateMemberRoles(
                                tenantId, owner2, new UpdateTenantMemberRolesCommand(Set.of(), false)));

                List<Future<Outcome>> futures = executor.invokeAll(List.of(demote1, demote2));
                List<Outcome> outcomes = List.of(
                        futures.get(0).get(5, TimeUnit.SECONDS),
                        futures.get(1).get(5, TimeUnit.SECONDS));

                assertThat(outcomes).containsExactlyInAnyOrder(Outcome.SUCCESS, Outcome.LAST_OWNER_PROTECTED);
                assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                        tenantId, TenantMemberStatus.ACTIVE)).isEqualTo(1L);
            }
        }
    }

    @Test
    @DisplayName("并发降级与移除不同 Owner：恰好 1 个成功、1 个受最后 Owner 保护拦截")
    void shouldProtectLastActiveOwnerWhenDemoteAndRemoveRace() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 6; round++) {
                String tenantId = "t_owner_mixed_race_" + round;
                long owner1 = 4_000L + round * 10L + 1;
                long owner2 = 4_000L + round * 10L + 2;
                tenantRepository.save(Tenant.create(tenantId, "Mixed Race " + round, null, null, null, null, null, null));
                tenantMemberRepository.save(TenantMember.create(tenantId, owner1, true, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tenantId, owner2, true, Set.of()));

                CyclicBarrier startBarrier = new CyclicBarrier(2);
                Callable<Outcome> demote1 = () -> runOwnerAction(startBarrier, () ->
                        tenantMemberApplicationService.updateMemberRoles(
                                tenantId, owner1, new UpdateTenantMemberRolesCommand(Set.of(), false)));
                Callable<Outcome> remove2 = () -> runOwnerAction(startBarrier, () ->
                        tenantMemberApplicationService.removeMember(tenantId, owner2));

                List<Future<Outcome>> futures = executor.invokeAll(List.of(demote1, remove2));
                List<Outcome> outcomes = List.of(
                        futures.get(0).get(5, TimeUnit.SECONDS),
                        futures.get(1).get(5, TimeUnit.SECONDS));

                assertThat(outcomes).containsExactlyInAnyOrder(Outcome.SUCCESS, Outcome.LAST_OWNER_PROTECTED);
                assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                        tenantId, TenantMemberStatus.ACTIVE)).isEqualTo(1L);
            }
        }
    }

    @Test
    @DisplayName("账号注销清理唯一活跃 Owner：不自动提权普通成员，允许进入无 Owner 待接管状态并记录 WARN 告警")
    void shouldAllowOrphanedTenantWithoutAutoPromotionWhenSoleOwnerAccountDeleted() {
        String tenantId = "t_orphan";
        tenantRepository.save(Tenant.create(tenantId, "Orphan Tenant", null, null, null, null, null, null));
        tenantMemberRepository.save(TenantMember.create(tenantId, 501L, true, Set.of(1L)));
        tenantMemberRepository.save(TenantMember.create(tenantId, 502L, false, Set.of(2L)));

        Logger logger = (Logger) LoggerFactory.getLogger(TenantMembershipCommandImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            tenantMembershipCommand.removeAllMembershipsForAccount(501L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(tenantMemberRepository.findByTenantIdAndAccountId(tenantId, 501L)).isEmpty();
        TenantMember remainingMember = tenantMemberRepository.findByTenantIdAndAccountId(tenantId, 502L)
                .orElseThrow();
        assertThat(remainingMember.isOwner()).isFalse();
        assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                tenantId, TenantMemberStatus.ACTIVE)).isZero();

        assertThat(appender.list)
                .anySatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage())
                            .contains("无 Owner 待接管状态")
                            .contains(tenantId)
                            .contains("501");
                });
    }

    @Test
    @DisplayName("账号注销清理 Owner 与另一名 Owner 降级并发：租户行锁串行化，避免产生 0 Owner 写偏斜")
    void shouldSerializeAccountDeletionAndConcurrentOwnerDemotion() throws Exception {
        String tenantId = "t_delete_vs_demote";
        tenantRepository.save(Tenant.create(tenantId, "Delete vs Demote", null, null, null, null, null, null));
        tenantMemberRepository.save(TenantMember.create(tenantId, 601L, true, Set.of()));
        tenantMemberRepository.save(TenantMember.create(tenantId, 602L, true, Set.of()));

        CountDownLatch deletionLockedTenant = new CountDownLatch(1);
        CountDownLatch releaseDeletion = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // 事务 1 先锁定租户行再执行账号注销（同一事务中复用行锁），验证事务 2 降级 602 在提交前阻塞、提交后失败
            Future<?> deleteTx = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                tenantRepository.findByTenantIdForUpdate(tenantId).orElseThrow();
                deletionLockedTenant.countDown();
                awaitLatch(releaseDeletion);
                tenantMembershipCommand.removeAllMembershipsForAccount(601L);
            }));

            assertThat(deletionLockedTenant.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> demoteTx = executor.submit(() -> tenantMemberApplicationService.updateMemberRoles(
                    tenantId, 602L, new UpdateTenantMemberRolesCommand(Set.of(), false)));

            assertThatThrownBy(() -> demoteTx.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseDeletion.countDown();
            deleteTx.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> demoteTx.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DomainException.class)
                    .cause()
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_LAST_OWNER_PROTECTED);

            assertThat(tenantMemberRepository.findByTenantIdAndAccountId(tenantId, 601L)).isEmpty();
            TenantMember remainingOwner = tenantMemberRepository.findByTenantIdAndAccountId(tenantId, 602L)
                    .orElseThrow();
            assertThat(remainingOwner.isOwner()).isTrue();
            assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                    tenantId, TenantMemberStatus.ACTIVE)).isEqualTo(1L);
        }
    }

    @Test
    @DisplayName("账号注销清理多名 Owner 之一：保留其余活跃 Owner 且不产出待接管 WARN 告警")
    void shouldNotWarnOrphanedTenantWhenOtherActiveOwnerRemainsOnAccountDeletion() {
        String tenantId = "t_two_owners_delete";
        tenantRepository.save(Tenant.create(tenantId, "Two Owners", null, null, null, null, null, null));
        tenantMemberRepository.save(TenantMember.create(tenantId, 651L, true, Set.of()));
        tenantMemberRepository.save(TenantMember.create(tenantId, 652L, true, Set.of()));

        Logger logger = (Logger) LoggerFactory.getLogger(TenantMembershipCommandImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            tenantMembershipCommand.removeAllMembershipsForAccount(651L);
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(tenantMemberRepository.findByTenantIdAndAccountId(tenantId, 651L)).isEmpty();
        assertThat(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                tenantId, TenantMemberStatus.ACTIVE)).isEqualTo(1L);
        assertThat(appender.list)
                .noneMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("无 Owner 待接管状态"));
    }

    @Test
    @DisplayName("停用租户或调低配额与并发添加成员交错：租户行锁串行化，后续添加看到最新状态与配额")
    void shouldSerializeSuspendOrQuotaUpdateWithConcurrentAddMember() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // 1. 停用租户与并发添加成员交错
            String suspendTenantId = "t_suspend_vs_add";
            tenantRepository.save(Tenant.create(suspendTenantId, "Suspend Race", null, null, null, null, 10, null));
            CountDownLatch suspendLocked = new CountDownLatch(1);
            CountDownLatch releaseSuspend = new CountDownLatch(1);

            Future<?> suspendTx = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                tenantRepository.findByTenantIdForUpdate(suspendTenantId).orElseThrow();
                suspendLocked.countDown();
                awaitLatch(releaseSuspend);
                tenantApplicationService.suspendTenant(suspendTenantId);
            }));

            assertThat(suspendLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> addDuringSuspend = executor.submit(() -> tenantMemberApplicationService.addMember(
                    suspendTenantId, new AddTenantMemberCommand(701L, Set.of(), false)));
            assertThatThrownBy(() -> addDuringSuspend.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseSuspend.countDown();
            suspendTx.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> addDuringSuspend.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(ForbiddenException.class)
                    .cause()
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);
            assertThat(tenantMemberRepository.findByTenantIdAndAccountId(suspendTenantId, 701L)).isEmpty();

            // 2. 调低 maxMembers 与并发添加成员交错
            String quotaLowerTenantId = "t_lower_quota_vs_add";
            tenantRepository.save(Tenant.create(quotaLowerTenantId, "Lower Quota", null, null, null, null, 5, null));
            tenantMemberRepository.save(TenantMember.create(quotaLowerTenantId, 710L, true, Set.of()));
            CountDownLatch quotaLocked = new CountDownLatch(1);
            CountDownLatch releaseQuota = new CountDownLatch(1);

            Future<?> lowerQuotaTx = executor.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                tenantRepository.findByTenantIdForUpdate(quotaLowerTenantId).orElseThrow();
                quotaLocked.countDown();
                awaitLatch(releaseQuota);
                tenantApplicationService.updateTenant(quotaLowerTenantId,
                        new UpdateTenantCommand(null, null, null, null, null, 1));
            }));

            assertThat(quotaLocked.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> addDuringLowerQuota = executor.submit(() -> tenantMemberApplicationService.addMember(
                    quotaLowerTenantId, new AddTenantMemberCommand(711L, Set.of(), false)));
            assertThatThrownBy(() -> addDuringLowerQuota.get(200, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            releaseQuota.countDown();
            lowerQuotaTx.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> addDuringLowerQuota.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DomainException.class)
                    .cause()
                    .extracting(e -> ((DomainException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);
            assertThat(tenantMemberRepository.countByTenantIdAndStatus(quotaLowerTenantId, TenantMemberStatus.ACTIVE))
                    .isEqualTo(1L);
        }
    }

    @Test
    @DisplayName("双账号跨多共享租户并发注销：按租户编码升序加锁无死锁且全部清理干净")
    void shouldPreventDeadlockWhenTwoAccountsDeletedConcurrentlyAcrossSharedTenants() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 6; round++) {
                String tA = "t_deadlock_a_" + round;
                String tB = "t_deadlock_b_" + round;
                String tC = "t_deadlock_c_" + round;
                long acc1 = 8_000L + round * 10L + 1;
                long acc2 = 8_000L + round * 10L + 2;

                tenantRepository.save(Tenant.create(tC, "C", null, null, null, null, null, null));
                tenantRepository.save(Tenant.create(tA, "A", null, null, null, null, null, null));
                tenantRepository.save(Tenant.create(tB, "B", null, null, null, null, null, null));

                // 刻意交错插入顺序，验证清理时统一按字典序升序加锁不会互锁死锁
                tenantMemberRepository.save(TenantMember.create(tC, acc1, true, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tA, acc1, false, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tB, acc1, true, Set.of()));

                tenantMemberRepository.save(TenantMember.create(tA, acc2, true, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tC, acc2, false, Set.of()));
                tenantMemberRepository.save(TenantMember.create(tB, acc2, false, Set.of()));

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<?> f1 = executor.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    tenantMembershipCommand.removeAllMembershipsForAccount(acc1);
                    return null;
                });
                Future<?> f2 = executor.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    tenantMembershipCommand.removeAllMembershipsForAccount(acc2);
                    return null;
                });

                f1.get(10, TimeUnit.SECONDS);
                f2.get(10, TimeUnit.SECONDS);

                assertThat(tenantMemberRepository.findDistinctTenantIdsByAccountId(acc1)).isEmpty();
                assertThat(tenantMemberRepository.findDistinctTenantIdsByAccountId(acc2)).isEmpty();
            }
        }
    }

    private static Outcome runOwnerAction(CyclicBarrier barrier, Runnable action) throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return Outcome.SUCCESS;
        } catch (DomainException ex) {
            return ex.getErrorCode() == TenantErrorCode.TENANT_LAST_OWNER_PROTECTED
                    ? Outcome.LAST_OWNER_PROTECTED
                    : Outcome.OTHER_ERROR;
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for release latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for release latch", e);
        }
    }

    private enum Outcome {
        SUCCESS,
        LIMIT_EXCEEDED,
        LAST_OWNER_PROTECTED,
        OTHER_ERROR
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class,
            TransactionManagerCustomizationAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            JpaConfig.class
    })
    @EntityScan(basePackageClasses = Tenant.class)
    @EnableJpaRepositories(basePackageClasses = TenantRepository.class)
    @Import({TenantAvailabilityQueryImpl.class, TenantInvitationApplicationService.class, TenantApplicationService.class, TenantMemberApplicationService.class, TenantMembershipCommandImpl.class})
    static class TestApp {
    }
}
