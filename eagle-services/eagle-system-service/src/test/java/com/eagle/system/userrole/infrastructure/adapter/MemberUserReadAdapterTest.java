package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.datajpa.config.JpaConfig;
import com.eagle.system.tenant.application.support.TenantMembershipQueryImpl;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.repository.UserSpecification;
import com.eagle.system.userrole.domain.repository.UserSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.time.LocalDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MemberUserReadAdapterTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.datasource.url=jdbc:h2:mem:member_read;MODE=PostgreSQL",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
                "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"})
class MemberUserReadAdapterTest {

    @SpringBootConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class, TransactionManagerCustomizationAutoConfiguration.class,
            TransactionAutoConfiguration.class, JpaConfig.class})
    @EntityScan(basePackageClasses = {User.class, TenantMember.class})
    @EnableJpaRepositories(basePackageClasses = {UserRepository.class, TenantMemberRepository.class})
    @Import({TenantMembershipQueryImpl.class, MemberUserReadAdapter.class})
    static class App {}

    @Autowired UserRepository users;
    @Autowired TenantMemberRepository members;
    @Autowired MemberUserReads reads;

    @Test
    @DisplayName("成员条件用于内容、总数与统计，排除停用、孤立成员与其他租户，角色过滤后稳定翻页")
    void shouldApplyMembershipToPageAndAggregateWhenAccountsOverlap() {
        for (long i = 1; i <= 6; i++) {
            if (i != 6) {
                users.save(User.create(i, i == 1 ? "ROOT" : "actor" + i, null,
                        new UserProfile(null, null, "姓名" + i, null, null)));
            }
            var member = TenantMember.create(i == 5 ? "other" : "sample", i, false,
                    i == 1 ? Set.of(4L) : Set.of(4L, 7L));
            if (i == 4) {
                member.disable();
            }
            members.save(member);
        }
        members.save(TenantMember.create("other", 2L, false, Set.of(7L)));
        var page = PageRequest.of(0, 1);
        assertThat(reads.byRole("sample", 7L, page).getTotalElements()).isEqualTo(2);
        assertThat(reads.byRole("sample", 7L, page).getContent()).extracting(User::getUsername).containsExactly("actor2");
        assertThat(reads.byRole("sample", 7L, page.next()).getContent()).extracting(User::getUsername).containsExactly("actor3");
        assertThat(reads.byRole("sample", 99L, page)).isEmpty();
        assertThat(users.count(reads.active("sample").and(UserSpecification.usernameLike("actor")))).isEqualTo(2);
        assertThat(reads.summaries("sample", page).getTotalElements()).isEqualTo(3);
        assertThat(reads.summaries("sample", page.next()).getContent()).extracting(UserSummary::getFullName)
                .containsExactly("姓名2");
        assertThat(reads.summaries("empty", page)).isEmpty();
        assertThat(reads.counts("sample", "root", LocalDateTime.now().minusDays(1)))
                .isEqualTo(new MemberUserReads.Counts(2, 2));
        assertThat(reads.counts("empty", "root", LocalDateTime.now())).isEqualTo(new MemberUserReads.Counts(0, 0));
    }
}
