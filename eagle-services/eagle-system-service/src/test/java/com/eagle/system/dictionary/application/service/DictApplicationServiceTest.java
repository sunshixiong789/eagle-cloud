package com.eagle.system.dictionary.application.service;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.dictionary.application.command.CreateDictCommand;
import com.eagle.system.dictionary.application.command.CreateDictItemCommand;
import com.eagle.system.dictionary.application.dto.DictView;
import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.domain.model.enums.DictErrorCode;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.repository.DictRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DictApplicationServiceTest {

    private static final Long DICT_ID = 10L;

    @Mock
    DictRepository dictRepository;
    @InjectMocks
    DictApplicationService service;

    private Dict sampleDict() {
        Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
        ReflectionTestUtils.setField(dict, "id", DICT_ID);
        return dict;
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableCaching
    static class CacheConfiguration {
        @org.springframework.context.annotation.Bean
        com.eagle.system.dictionary.infrastructure.DictionaryRevision dictionaryRevision() {
            return org.mockito.Mockito.mock(com.eagle.system.dictionary.infrastructure.DictionaryRevision.class);
        }
    }

    @Test
    @DisplayName("批查仅命中部分字典时，创建缺失字典在提交后失效，回滚保持原快照")
    void shouldInvalidatePartialBatchOnlyWhenCreationCommits() {
        var existing = sampleDict();
        var added = Dict.create(DictType.NOTICE_TYPE, "通知", null, null);
        ReflectionTestUtils.setField(added, "id", DICT_ID + 1L);
        var types = List.of("USER_STATUS", "NOTICE_TYPE");
        var keys = List.of(DictType.USER_STATUS, DictType.NOTICE_TYPE);
        when(dictRepository.findByDictTypeIn(keys)).thenReturn(List.of(existing)).thenReturn(List.of(existing, added));
        when(dictRepository.save(any(Dict.class))).thenReturn(added);
        var caches = new ConcurrentMapCacheManager("DICT_TYPE", "DICT_TYPES");
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(CacheConfiguration.class);
            context.registerBean(CacheManager.class, () -> new TransactionAwareCacheManagerProxy(caches));
            context.registerBean(DictApplicationService.class, () -> service);
            context.refresh();
            var cached = context.getBean(DictApplicationService.class);
            assertThat(cached.getDictByTypes(types)).hasSize(1);
            for (boolean commit : List.of(false, true)) {
                TransactionSynchronizationManager.initSynchronization();
                try {
                    cached.createDict(new CreateDictCommand("NOTICE_TYPE", "通知", null, null));
                    assertThat(cached.getDictByTypes(types)).hasSize(1);
                    if (commit) {
                        TransactionSynchronizationUtils.triggerAfterCommit();
                    }
                    TransactionSynchronizationUtils.triggerAfterCompletion(commit
                            ? TransactionSynchronization.STATUS_COMMITTED : TransactionSynchronization.STATUS_ROLLED_BACK);
                } finally {
                    TransactionSynchronizationManager.clearSynchronization();
                }
                assertThat(cached.getDictByTypes(types)).hasSize(commit ? 2 : 1);
            }
            verify(dictRepository, times(2)).findByDictTypeIn(keys);
        }
    }

    @Test
    @DisplayName("升级后单条和批量查询跳过旧快照，删除字典时同一缓存区内各版本一起失效")
    void shouldSkipLegacyEntriesAndEvictBothVersionsWhenDictionaryDeleted() {
        var caches = new ConcurrentMapCacheManager("DICT_TYPE", "DICT_TYPES");
        var single = (ConcurrentMapCache) caches.getCache("DICT_TYPE");
        var batch = (ConcurrentMapCache) caches.getCache("DICT_TYPES");
        String type = DictType.USER_STATUS.name();
        List<String> types = List.of(type);
        single.put(type, "legacy");
        single.put("v3:" + type, "before-tree-repair");
        single.put("v4:" + type, "before-global-scope");
        batch.put(types, "legacy");
        batch.put("v3:1:" + types, "before-tree-repair");
        batch.put("v4:1:" + types, "before-global-scope");

        Dict dict = sampleDict();
        when(dictRepository.findByDictType(DictType.USER_STATUS)).thenReturn(Optional.of(dict));
        when(dictRepository.findByDictTypeIn(List.of(DictType.USER_STATUS))).thenReturn(List.of(dict));
        when(dictRepository.findForTreeUpdate(DICT_ID)).thenReturn(Optional.of(dict));

        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(CacheConfiguration.class);
            context.registerBean(ConcurrentMapCacheManager.class, () -> caches);
            context.registerBean(DictApplicationService.class, () -> service);
            context.refresh();
            var cachedService = context.getBean(DictApplicationService.class);

            var response = cachedService.getDictByType(type);
            assertThat(cachedService.getDictByType(type)).isEqualTo(response);
            assertThat(cachedService.getDictByTypes(types)).containsExactly(response);
            assertThat(cachedService.getDictByTypes(types)).containsExactly(response);
            verify(dictRepository).findByDictType(DictType.USER_STATUS);
            verify(dictRepository).findByDictTypeIn(List.of(DictType.USER_STATUS));

            cachedService.deleteDict(DICT_ID);
            assertThat(single.getNativeCache()).isEmpty();
            assertThat(batch.getNativeCache()).isEmpty();
        }
    }

    @Nested
    @DisplayName("createDict")
    class Create {
        @Test
        @DisplayName("应创建")
        void shouldCreate() {
            CreateDictCommand cmd = new CreateDictCommand("USER_STATUS", "用户状态", null, null);
            Dict saved = sampleDict();
            when(dictRepository.save(any(Dict.class))).thenReturn(saved);

            DictView response = service.createDict(cmd);

            assertEquals("USER_STATUS", response.dictType());
            verify(dictRepository).save(any(Dict.class));
        }
    }

    @Nested
    @DisplayName("deleteDict")
    class Delete {
        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(dictRepository.findForTreeUpdate(DICT_ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class, () -> service.deleteDict(DICT_ID));
            assertEquals(DictErrorCode.DICT_NOT_FOUND, ex.getErrorCode());
            verify(dictRepository, never()).delete(any());
        }

        @Test
        @DisplayName("应删除")
        void shouldDelete() {
            Dict dict = sampleDict();
            when(dictRepository.findForTreeUpdate(DICT_ID)).thenReturn(Optional.of(dict));
            service.deleteDict(DICT_ID);
            verify(dictRepository).delete(dict);
        }
    }

    @Nested
    @DisplayName("getDictById")
    class GetById {
        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(dictRepository.findById(DICT_ID)).thenReturn(Optional.empty());
            assertThrows(NotFoundException.class, () -> service.getDictById(DICT_ID));
        }
    }

    @Nested
    @DisplayName("createDictItem")
    class CreateItem {
        @Test
        @DisplayName("应添加Item")
        void shouldAddItem() {
            Dict dict = sampleDict();
            when(dictRepository.findForTreeUpdate(DICT_ID)).thenReturn(Optional.of(dict));
            when(dictRepository.saveAndFlush(dict)).thenAnswer(invocation -> {
                var persisted = dict.getDictItems().getLast();
                ReflectionTestUtils.setField(persisted, "id", 101L);
                ReflectionTestUtils.setField(persisted, "createTime", java.time.LocalDateTime.now());
                return dict;
            });

            CreateDictItemCommand cmd = new CreateDictItemCommand("ACTIVE", "已激活", 0L, null, 1, null);

            var itemResponse = service.createDictItem(DICT_ID, cmd);
            assertEquals(101L, itemResponse.id());
            assertThat(itemResponse.createTime()).isNotNull();
            assertEquals("ACTIVE", itemResponse.itemValue());
            assertEquals(1, dict.getDictItems().size());
            verify(dictRepository).saveAndFlush(dict);
        }
    }

    @Test
    @DisplayName("更新非末尾字典项时返回指定项，其他字典项保持不变")
    void shouldReturnRequestedItemWhenUpdatingEarlierEntry() {
        var dict = sampleDict();
        var first = dict.addItem("FIRST", "原标签", 0L, null, 1, null);
        var second = dict.addItem("LAST", "末项", 0L, null, 2, null);
        ReflectionTestUtils.setField(first, "id", 101L);
        ReflectionTestUtils.setField(second, "id", 102L);
        when(dictRepository.findForTreeUpdate(DICT_ID)).thenReturn(Optional.of(dict));
        var changed = service.updateDictItem(DICT_ID, 101L,
                new com.eagle.system.dictionary.application.command.UpdateDictItemCommand(
                        null, "新标签", null, null, null));
        assertThat(changed.id()).isEqualTo(101L);
        assertThat(changed.name()).isEqualTo("新标签");
        assertThat(second.getName()).isEqualTo("末项");
        verify(dictRepository).saveAndFlush(dict);
    }

    @Test
    @DisplayName("字典查询在失效后才完成时，单查和批查都只能回填旧代次")
    void shouldKeepLateResultInOldGenerationWhenDictionaryChanges() {
        var caches = new ConcurrentMapCacheManager("DICT_TYPE", "DICT_TYPES");
        var version = new java.util.concurrent.atomic.AtomicLong();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(CacheConfiguration.class);
            context.registerBean(ConcurrentMapCacheManager.class, () -> caches);
            context.registerBean(DictApplicationService.class, () -> service);
            context.refresh();
            var revision = context.getBean(com.eagle.system.dictionary.infrastructure.DictionaryRevision.class);
            when(revision.current()).thenAnswer(call -> version.get());
            var cached = context.getBean(DictApplicationService.class);
            var type = DictType.USER_STATUS;
            var original = sampleDict();
            var after = Dict.create(type, "变更后", null, null);
            ReflectionTestUtils.setField(after, "id", DICT_ID);
            when(dictRepository.findByDictType(type)).thenAnswer(call -> {
                version.incrementAndGet();
                return Optional.of(original);
            }).thenReturn(Optional.of(after));
            when(dictRepository.findByDictTypeIn(List.of(type))).thenAnswer(call -> {
                version.incrementAndGet();
                return List.of(original);
            }).thenReturn(List.of(after));
            assertThat(cached.getDictByType(type.name()).dictName()).isEqualTo("用户状态");
            assertThat(cached.getDictByType(type.name()).dictName()).isEqualTo("变更后");
            assertThat(cached.getDictByTypes(List.of(type.name())).getFirst().dictName()).isEqualTo("用户状态");
            assertThat(cached.getDictByTypes(List.of(type.name())).getFirst().dictName()).isEqualTo("变更后");
        }
    }

    @Test
    @DisplayName("失效后跨租户单查和批查共享四个回源名额，过载时立即失败")
    void shouldBoundConcurrentLoadsWhenEvictionMisses() throws Exception {
        var blocked = new java.util.concurrent.CountDownLatch(4);
        var release = new java.util.concurrent.CountDownLatch(1);
        var dict = sampleDict();
        when(dictRepository.findByDictType(DictType.USER_STATUS)).thenAnswer(call -> {
            blocked.countDown();
            release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return Optional.of(dict);
        });
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var running = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(n -> pool.submit(() -> service.getDictByType("USER_STATUS"))).toList();
            try {
                assertThat(blocked.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                assertThrows(com.eagle.common.exception.ServiceException.class,
                        () -> service.getDictByTypes(List.of("USER_STATUS")));
            } finally {
                release.countDown();
            }
            for (var call : running) {
                assertThat(call.get().dictName()).isEqualTo("用户状态");
            }
        }
    }
}
