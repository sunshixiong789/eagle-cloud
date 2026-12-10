package com.eagle.system.dictionary.domain.model;

import com.eagle.datajpa.base.AuditableEntity;
import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import com.eagle.system.dictionary.domain.model.enums.DictStatus;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.model.enums.DictErrorCode;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 字典聚合根（充血模型）
 *
 * @author sunshixiong
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "sys_dict", comment = "字典类型表", indexes = {
        @Index(name = "idx_dict_type", columnList = "dict_type", unique = true)
})
public class Dict extends AuditableEntity {

    @OneToMany(mappedBy = "dictId", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DictItemEntity> dictItems = new ArrayList<>();

    @NotNull(message = "字典类型不能为空")
    @Column(nullable = false, unique = true, length = 50, comment = "字典类型")
    @Enumerated(EnumType.STRING)
    private DictType dictType;

    @NotBlank(message = "字典名称不能为空")
    @Size(max = 100, message = "字典名称长度不能超过100个字符")
    @Column(nullable = false, length = 100, comment = "字典名称")
    private String dictName;

    @Size(max = 255, message = "字典描述长度不能超过255个字符")
    @Column(length = 500, comment = "字典描述")
    private @Nullable String description;

    @Column(nullable = false, comment = "是否系统内置")
    private Boolean systemFlag = false;

    @NotNull(message = "字典状态不能为空")
    @Column(nullable = false, length = 20, comment = "字典状态")
    @Enumerated(EnumType.STRING)
    private DictStatus status = DictStatus.ACTIVE;

    @Size(max = 500, message = "备注长度不能超过500个字符")
    @Column(length = 500, comment = "备注")
    private @Nullable String remarks;

    // ==================== 业务方法（充血模型）====================

    /**
     * 创建字典（静态工厂方法）
     */
    public static Dict create(DictType dictType, String dictName,
                              @Nullable String description, @Nullable String remarks) {
        Dict dict = new Dict();
        dict.dictType = dictType;
        dict.dictName = dictName;
        dict.description = description;
        dict.remarks = remarks;
        dict.systemFlag = false;
        dict.status = DictStatus.ACTIVE;
        return dict;
    }

    /**
     * 更新字典信息
     */
    public void updateInfo(@Nullable String dictName, @Nullable String description, @Nullable String remarks) {
        if (dictName != null) {
            this.dictName = dictName;
        }
        if (description != null) {
            this.description = description;
        }
        if (remarks != null) {
            this.remarks = remarks;
        }
    }

    /**
     * 添加字典项
     *
     * @param itemValue   字典项值
     * @param name        字典项标签
     * @param parentId    父级字典项 ID（null 或 0 表示顶级）
     * @param description 描述
     * @param sortOrder   排序值
     * @param remarks     备注
     * @return 新创建的字典项
     */
    public DictItemEntity addItem(String itemValue, String name, @Nullable Long parentId,
                                  @Nullable String description, @Nullable Integer sortOrder,
                                  @Nullable String remarks) {
        if (parentId != null && parentId != 0L) {
            findItemById(parentId);
        }
        DictItemEntity item = DictItemEntity.create(
                this.getId(), itemValue, name, this.dictType,
                parentId, description, sortOrder, remarks
        );
        this.dictItems.add(item);
        return item;
    }

    /**
     * 获取字典项集合的只读视图，外部不得绕过聚合根方法直接增删。
     */
    public List<DictItemEntity> getDictItems() {
        return Collections.unmodifiableList(this.dictItems);
    }

    /**
     * 更新指定字典项信息。
     */
    public DictItemEntity updateItem(Long itemId, @Nullable String itemValue, @Nullable String name,
                                     @Nullable String description, @Nullable Integer sortOrder,
                                     @Nullable String remarks) {
        DictItemEntity item = findItemById(itemId);
        item.updateInfo(itemValue, name, description, sortOrder, remarks);
        return item;
    }

    /**
     * 激活指定字典项。
     */
    public void activateItem(Long itemId) {
        findItemById(itemId).activate();
    }

    /**
     * 停用指定字典项。
     */
    public void deactivateItem(Long itemId) {
        findItemById(itemId).deactivate();
    }

    /**
     * 根据 ID 查找字典项
     *
     * @param itemId 字典项 ID
     * @return 字典项
     * @throws com.eagle.common.exception.NotFoundException 当字典项不存在时
     */
    public DictItemEntity findItemById(Long itemId) {
        return this.dictItems.stream()
                .filter(item -> itemId.equals(item.getId()))
                .findFirst()
                .orElseThrow(DictErrorCode.DICT_ITEM_NOT_FOUND::toNotFoundException);
    }

    /**
     * 根据 ID 移除字典项
     *
     * @param itemId 字典项 ID
     */
    public void removeItemById(Long itemId) {
        DictItemEntity item = findItemById(itemId);
        if (dictItems.stream().anyMatch(child -> itemId.equals(child.getParentId()))) {
            throw DictErrorCode.DICT_ITEM_HAS_CHILDREN.toConflictException();
        }
        this.dictItems.remove(item);
    }

    /**
     * 激活字典
     */
    public void activate() {
        this.status = DictStatus.ACTIVE;
    }

    /**
     * 停用字典
     */
    public void deactivate() {
        this.status = DictStatus.INACTIVE;
    }

    /**
     * 判断是否为系统内置字典
     */
    public boolean isSystem() {
        return Boolean.TRUE.equals(this.systemFlag);
    }
}
