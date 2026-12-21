package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.datajpa.config.JpaConfig;
import com.eagle.system.tenant.application.support.TenantMembershipQueryImpl;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.repository.UserSpecification;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 加载实际 System 包中的读适配器，在临时 PostgreSQL 中比较旧的全量 ID 传输与当前查询。 */
@SpringBootConfiguration(proxyBeanMethods = false)
@ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
        DataJpaRepositoriesAutoConfiguration.class, TransactionManagerCustomizationAutoConfiguration.class,
        TransactionAutoConfiguration.class, JpaConfig.class})
@EntityScan(basePackageClasses = {User.class, TenantMember.class})
@EnableJpaRepositories(basePackageClasses = {UserRepository.class, TenantMemberRepository.class})
@Import({TenantMembershipQueryImpl.class, MemberUserReadAdapter.class})
public class MembershipProbe implements StatementInspector {
    private static final ThreadLocal<List<Integer>> PARAMS = ThreadLocal.withInitial(ArrayList::new);
    private static final PageRequest FIRST = PageRequest.of(0, 20, Sort.by("createTime", "id").descending());
    private static final com.sun.management.ThreadMXBean HEAP =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    @Override
    public String inspect(String sql) {
        PARAMS.get().add((int) sql.chars().filter(c -> c == '?').count());
        return sql;
    }

    private static void require(boolean ok) {
        if (!ok) {
            throw new AssertionError("租户筛选、计数、翻页或参数不符合预期");
        }
    }

    private static long legacy(JdbcTemplate db, int size) {
        long before = HEAP.getCurrentThreadAllocatedBytes();
        var ids = Set.copyOf(db.queryForList("select account_id from sys_tenant_member where tenant_id=? "
                + "and status='ACTIVE'", Long.class, "large" + size));
        require(ids.size() == size);
        return HEAP.getCurrentThreadAllocatedBytes() - before;
    }

    private static long measure(MemberUserReads reads, UserRepository users, TenantMembershipQuery membership, int size) {
        PARAMS.get().clear();
        long before = HEAP.getCurrentThreadAllocatedBytes();
        var first = users.findAll(reads.active("large" + size).and(UserSpecification.usernameLike("sample")), FIRST);
        var keys = first.stream().map(User::getAccountId).toList();
        require(first.getTotalElements() == size && keys.size() == 20);
        require(membership.findMemberRoleIdsByAccountIds("large" + size, keys).size() == 20);
        require(reads.byRole("large" + size, 7L, FIRST).getTotalElements() == size / 2);
        var next = reads.summaries("large" + size, FIRST.next());
        require(next.getTotalElements() == size && next.stream().noneMatch(u -> u.getUsername().equals("sample" + size)));
        require(Collections.disjoint(first.stream().map(User::getId).toList(), next.stream().map(v -> v.getId()).toList()));
        var counts = reads.counts("large" + size, "root", LocalDateTime.of(2025, 1, 1, 0, 0));
        require(counts.total() == size && counts.recent() == size / 2);
        require(reads.summaries("empty", FIRST).isEmpty());
        require(Collections.max(PARAMS.get()) <= 24);
        return HEAP.getCurrentThreadAllocatedBytes() - before;
    }

    public static void main(String[] args) throws Exception {
        var app = new SpringApplicationBuilder(MembershipProbe.class).web(WebApplicationType.NONE);
        try (var context = app.run("--spring.config.name=membership-probe", "--spring.cloud.consul.enabled=false",
                "--spring.jpa.hibernate.ddl-auto=none", "--spring.datasource.username=postgres",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:" + Integer.parseInt(args[0]) + "/postgres",
                "--spring.jpa.properties.hibernate.session_factory.statement_inspector=" + MembershipProbe.class.getName(),
                "--logging.level.root=ERROR")) {
            var db = new JdbcTemplate(context.getBean(DataSource.class));
            var users = context.getBean(UserRepository.class);
            var reads = context.getBean(MemberUserReads.class);
            var members = context.getBean(TenantMembershipQuery.class);
            for (int size : List.of(1000, 10000, 100000)) {
                legacy(db, size);
                measure(reads, users, members, size);
                try (var pool = Executors.newSingleThreadExecutor()) {
                    var go = new AtomicBoolean(true);
                    var other = pool.submit(() -> {
                        var latencies = new ArrayList<Double>();
                        do {
                            long started = System.nanoTime();
                            require(reads.summaries("small", FIRST).getTotalElements() == 30);
                            latencies.add((System.nanoTime() - started) / 1e6);
                            Thread.sleep(10);
                        } while (go.get() || latencies.size() < 20);
                        Collections.sort(latencies);
                        return latencies.get((int) Math.ceil(latencies.size() * .95) - 1);
                    });
                    long oldBytes;
                    long newBytes;
                    try {
                        oldBytes = legacy(db, size);
                        newBytes = measure(reads, users, members, size);
                    } finally {
                        go.set(false);
                    }
                    System.out.printf(Locale.ROOT, "S15 members=%d idRowsBefore=%d pageKeys=20 oldIdListBytes=%d "
                                    + "newReadBytes=%d binds=%s smallP95Ms=%.2f%n",
                            size, size, oldBytes, newBytes, PARAMS.get(), other.get());
                }
            }
        }
    }
}
