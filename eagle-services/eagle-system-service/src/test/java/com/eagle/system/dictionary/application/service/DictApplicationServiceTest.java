package com.eagle.system.dictionary.application.service;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.dictionary.application.mapper.DictItemMapper;
import com.eagle.system.dictionary.application.mapper.DictMapper;
import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.model.enums.DictErrorCode;
import com.eagle.system.dictionary.domain.repository.DictRepository;
import com.eagle.system.dictionary.interfaces.dto.request.CreateDictItemRequest;
import com.eagle.system.dictionary.interfaces.dto.request.CreateDictRequest;
import com.eagle.system.dictionary.interfaces.dto.response.DictItemResponse;
import com.eagle.system.dictionary.interfaces.dto.response.DictResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DictApplicationServiceTest {

    private static final Long DICT_ID = 10L;

    @Mock
    DictRepository dictRepository;
    @Mock
    DictMapper dictMapper;
    @Mock
    DictItemMapper dictItemMapper;
    @InjectMocks
    DictApplicationService service;

    private Dict sampleDict() {
        Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
        ReflectionTestUtils.setField(dict, "id", DICT_ID);
        return dict;
    }

    /** mapper 返回值占位：这些用例只验证聚合根状态，不关心响应字段。 */
    private static DictResponse anyDictResponse() {
        return new DictResponse(null, null, null, null, null, null, null, null, null);
    }

    private static DictItemResponse anyDictItemResponse() {
        return new DictItemResponse(null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableCaching
    static class CacheConfiguration {}

    @Test
    @DisplayName("升级后单条和批量查询跳过旧快照，删除字典时两代缓存一起失效")
    void shouldSkipLegacyEntriesAndEvictBothVersionsWhenDictionaryDeleted() {
        var caches = new ConcurrentMapCacheManager("DICT_TYPE", "DICT_TYPES");
        var single = (ConcurrentMapCache) caches.getCache("DICT_TYPE");
        var batch = (ConcurrentMapCache) caches.getCache("DICT_TYPES");
        String type = DictType.USER_STATUS.name();
        List<String> types = List.of(type);
        single.put(type, "legacy");
        batch.put(types, "legacy");

        Dict dict = sampleDict();
        when(dictRepository.findByDictType(DictType.USER_STATUS)).thenReturn(Optional.of(dict));
        when(dictRepository.findByDictTypeIn(List.of(DictType.USER_STATUS))).thenReturn(List.of(dict));
        when(dictMapper.toResponse(dict)).thenReturn(anyDictResponse());
        when(dictRepository.existsById(DICT_ID)).thenReturn(true);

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
            CreateDictRequest req = new CreateDictRequest("USER_STATUS", "用户状态", null, null);
            Dict saved = sampleDict();
            when(dictRepository.save(any(Dict.class))).thenReturn(saved);
            when(dictMapper.toResponse(saved)).thenReturn(anyDictResponse());

            service.createDict(req);

            verify(dictRepository).save(any(Dict.class));
        }
    }

    @Nested
    @DisplayName("deleteDict")
    class Delete {
        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(dictRepository.existsById(DICT_ID)).thenReturn(false);
            AppException ex = assertThrows(NotFoundException.class, () -> service.deleteDict(DICT_ID));
            assertEquals(DictErrorCode.DICT_NOT_FOUND, ex.getErrorCode());
            verify(dictRepository, never()).deleteById(any());
        }

        @Test
        @DisplayName("应删除")
        void shouldDelete() {
            when(dictRepository.existsById(DICT_ID)).thenReturn(true);
            service.deleteDict(DICT_ID);
            verify(dictRepository).deleteById(DICT_ID);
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
            when(dictRepository.findById(DICT_ID)).thenReturn(Optional.of(dict));
            when(dictRepository.save(dict)).thenReturn(dict);
            when(dictItemMapper.toResponse(any(DictItemEntity.class))).thenReturn(anyDictItemResponse());

            CreateDictItemRequest req = new CreateDictItemRequest("ACTIVE", "已激活", 0L, null, 1, null);

            service.createDictItem(DICT_ID, req);
            assertEquals(1, dict.getDictItems().size());
            verify(dictRepository).save(dict);
        }
    }
}
