package com.eagle.system.dictionary.application.service;

import com.eagle.common.exception.ConflictException;
import com.eagle.datajpa.config.JpaConfig;
import com.eagle.system.dictionary.application.command.CreateDictItemCommand;
import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.repository.DictRepository;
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
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = DictTreeTransactionTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:dict_tree;LOCK_TIMEOUT=10000",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"
})
class DictTreeTransactionTest {

    @Autowired DictRepository dictionaries;
    @Autowired DictApplicationService service;
    @Autowired TransactionTemplate transaction;

    @Test
    @DisplayName("新增子项事务持锁期间删除父项须等待，随后按已提交的子项拒绝删除")
    void shouldRejectParentRemovalWhenConcurrentChildCommits() throws Exception {
        Long id = dictionaries.save(Dict.create(DictType.USER_STATUS, "状态", null, null)).getId();
        Long parent = service.createDictItem(id,
                new CreateDictItemCommand("root", "父项", null, null, 0, null)).id();
        var attempting = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var removal = transaction.execute(tx -> {
                service.createDictItem(id, new CreateDictItemCommand("child", "子项", parent, null, 0, null));
                var future = executor.submit(() -> {
                    attempting.countDown();
                    service.deleteDictItem(id, parent);
                });
                try {
                    assertThat(attempting.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> future.get(150, TimeUnit.MILLISECONDS))
                            .isInstanceOf(java.util.concurrent.TimeoutException.class);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
                return future;
            });
            assertThatThrownBy(() -> removal.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(ConflictException.class);
        }
        assertThat(service.queryDictItems(id)).singleElement().satisfies(root -> assertThat(root.children()).hasSize(1));
    }

    @SpringBootConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class, TransactionManagerCustomizationAutoConfiguration.class,
            TransactionAutoConfiguration.class, JpaConfig.class})
    @EntityScan(basePackageClasses = Dict.class)
    @EnableJpaRepositories(basePackageClasses = DictRepository.class)
    @Import(DictApplicationService.class)
    static class TestApp {}
}
