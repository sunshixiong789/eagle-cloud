package com.eagle.system.dictionary.application.service;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.system.dictionary.application.command.CreateDictCommand;
import com.eagle.system.dictionary.application.command.CreateDictItemCommand;
import com.eagle.system.dictionary.application.command.UpdateDictCommand;
import com.eagle.system.dictionary.application.command.UpdateDictItemCommand;
import com.eagle.system.dictionary.application.dto.DictItemView;
import com.eagle.system.dictionary.application.dto.DictView;
import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import com.eagle.system.dictionary.domain.model.enums.DictErrorCode;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.repository.DictRepository;
import com.eagle.common.util.CacheLoadBudget;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 字典应用服务
 * <p>
 * 管理字典聚合根及其子实体（字典项）的所有操作。
 * 字典项的增删改通过 Dict 聚合根进行，遵循 DDD 聚合边界。
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
public class DictApplicationService {

    private final CacheLoadBudget dictLoads = new CacheLoadBudget(4);

    private final DictRepository dictRepository;

    // ==================== 字典操作 ====================

    /**
     * 创建字典
     */
    // 批查允许部分命中，创建此前不存在的字典也会改变已缓存的结果。
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public DictView createDict(CreateDictCommand command) {
        DictType dictType = DictType.valueOf(command.dictType());
        Dict dict = Dict.create(
                dictType,
                command.dictName(),
                command.description(),
                command.remarks()
        );

        Dict saved = dictRepository.save(dict);
        return DictView.of(saved);
    }

    /**
     * 更新字典
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public DictView updateDict(Long id, UpdateDictCommand command) {
        Dict dict = findDictById(id);
        dict.updateInfo(
                command.dictName(),
                command.description(),
                command.remarks()
        );

        Dict saved = dictRepository.save(dict);
        return DictView.of(saved);
    }

    /**
     * 删除字典（级联删除所有字典项）
     */
    @AuditLog(module = "字典管理", action = "删除字典", logArgs = false)
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void deleteDict(Long id) {
        dictRepository.delete(lockDictTree(id));
    }

    /**
     * 查询单个字典
     */
    @Transactional(readOnly = true)
    public DictView getDictById(Long id) {
        Dict dict = findDictById(id);
        return DictView.of(dict);
    }

    /**
     * 根据字典类型查询（含字典项树）
     * <p>
     * 供其他服务调用，结果缓存。字典或字典项变更时缓存自动失效。
     *
     * @param dictType 字典类型枚举名
     * @return 字典视图（含字典项树）
     */
    // 全局共享从 v5 起，避免复用切换租户模式前的旧快照。
    @Cacheable(value = "DICT_TYPE", key = "'v5:' + #dictType")
    @Transactional(readOnly = true)
    public DictView getDictByType(String dictType) {
        return dictLoads.load(() -> loadSingle(dictType));
    }

    private DictView loadSingle(String dictType) {
        DictType type = DictType.valueOf(dictType);
        Dict dict = dictRepository.findByDictType(type)
                .orElseThrow(DictErrorCode.DICT_NOT_FOUND::toNotFoundException);
        return DictView.of(dict)
                .withItems(buildDictItemTree(dict.getDictItems(), 0L));
    }

    /**
     * 根据多个字典类型批量查询（含字典项树）
     * <p>
     * 前端一次性加载多个字典，减少请求次数。
     *
     * @param dictTypes 字典类型列表，逗号分隔或集合
     * @return 字典视图列表（含字典项树）
     */
    @Cacheable(value = "DICT_TYPES", key = "'v5:' + #dictTypes.size() + ':' + #dictTypes.toString()")
    @Transactional(readOnly = true)
    public List<DictView> getDictByTypes(List<String> dictTypes) {
        return dictLoads.load(() -> loadBatch(dictTypes));
    }

    private List<DictView> loadBatch(List<String> dictTypes) {
        List<DictType> types = dictTypes.stream()
                .map(DictType::valueOf)
                .toList();
        List<Dict> list = dictRepository.findByDictTypeIn(types);
        return list.stream()
                .map(dict -> DictView.of(dict)
                        .withItems(buildDictItemTree(dict.getDictItems(), 0L)))
                .toList();
    }

    /**
     * 分页查询字典列表
     */
    @Transactional(readOnly = true)
    public Page<DictView> queryDict(Pageable pageable) {
        return dictRepository.findAll(pageable).map(DictView::of);
    }

    /**
     * 激活字典
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void activateDict(Long id) {
        Dict dict = findDictById(id);
        dict.activate();
        dictRepository.save(dict);
    }

    /**
     * 停用字典
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void deactivateDict(Long id) {
        Dict dict = findDictById(id);
        dict.deactivate();
        dictRepository.save(dict);
    }

    // ==================== 字典项操作（通过聚合根）====================

    /**
     * 添加字典项
     *
     * @param dictId  字典 ID
     * @param command 创建字典项命令
     * @return 字典项视图
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public DictItemView createDictItem(Long dictId, CreateDictItemCommand command) {
        Dict dict = lockDictTree(dictId);

        DictItemEntity item = dict.addItem(
                command.itemValue(),
                command.name(),
                command.parentId(),
                command.description(),
                command.sortOrder(),
                command.remarks()
        );

        dictRepository.saveAndFlush(dict);
        DictItemEntity persisted = dict.getDictItems().isEmpty() ? item : dict.getDictItems().getLast();
        return DictItemView.of(persisted);
    }

    /**
     * 更新字典项
     *
     * @param dictId  字典 ID
     * @param itemId  字典项 ID
     * @param command 更新字典项命令
     * @return 字典项视图
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public DictItemView updateDictItem(Long dictId, Long itemId, UpdateDictItemCommand command) {
        Dict dict = findDictById(dictId);
        DictItemEntity item = dict.updateItem(
                itemId,
                command.itemValue(),
                command.name(),
                command.description(),
                command.sortOrder(),
                command.remarks()
        );

        dictRepository.saveAndFlush(dict);
        DictItemEntity persisted = dict.getDictItems().isEmpty() ? item : dict.getDictItems().getLast();
        return DictItemView.of(persisted);
    }

    /**
     * 删除字典项
     *
     * @param dictId 字典 ID
     * @param itemId 字典项 ID
     */
    @AuditLog(module = "字典管理", action = "删除字典项", logArgs = false)
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void deleteDictItem(Long dictId, Long itemId) {
        Dict dict = lockDictTree(dictId);
        dict.removeItemById(itemId);
        dictRepository.save(dict);
    }

    /**
     * 查询单个字典项
     *
     * @param dictId 字典 ID
     * @param itemId 字典项 ID
     * @return 字典项视图
     */
    @Transactional(readOnly = true)
    public DictItemView getDictItemById(Long dictId, Long itemId) {
        Dict dict = findDictById(dictId);
        DictItemEntity item = dict.findItemById(itemId);
        return DictItemView.of(item);
    }

    /**
     * 查询字典下的字典项树
     *
     * @param dictId 字典 ID
     * @return 字典项树形列表
     */
    @Transactional(readOnly = true)
    public List<DictItemView> queryDictItems(Long dictId) {
        Dict dict = findDictById(dictId);
        return buildDictItemTree(dict.getDictItems(), 0L);
    }

    /**
     * 激活字典项
     *
     * @param dictId 字典 ID
     * @param itemId 字典项 ID
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void activateDictItem(Long dictId, Long itemId) {
        Dict dict = findDictById(dictId);
        dict.activateItem(itemId);
        dictRepository.save(dict);
    }

    /**
     * 停用字典项
     *
     * @param dictId 字典 ID
     * @param itemId 字典项 ID
     */
    @Caching(evict = {
            @CacheEvict(value = "DICT_TYPE", allEntries = true),
            @CacheEvict(value = "DICT_TYPES", allEntries = true)
    })
    @Transactional(rollbackFor = Exception.class)
    public void deactivateDictItem(Long dictId, Long itemId) {
        Dict dict = findDictById(dictId);
        dict.deactivateItem(itemId);
        dictRepository.save(dict);
    }

    // ==================== 私有方法 ====================

    private Dict lockDictTree(Long id) {
        return dictRepository.findForTreeUpdate(id)
                .orElseThrow(DictErrorCode.DICT_NOT_FOUND::toNotFoundException);
    }

    private Dict findDictById(Long id) {
        return dictRepository.findById(id)
                .orElseThrow(DictErrorCode.DICT_NOT_FOUND::toNotFoundException);
    }

    private List<DictItemView> buildDictItemTree(List<DictItemEntity> allItems, Long parentId) {
        return allItems.stream()
                .filter(item -> Objects.equals(item.getParentId(), parentId))
                .sorted(Comparator.comparing(DictItemEntity::getSortOrder,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                // record 不可变：先递归生成子节点，再连同子节点一次性构造父节点
                .map(item -> DictItemView.of(item,
                        buildDictItemTree(allItems, item.getId())))
                .toList();
    }
}
