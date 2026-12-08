package com.eagle.system.dictionary.application.dto;

import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 字典项读模型（支持树形子节点及缓存序列化）。
 */
public record DictItemView(
        Long id,
        Long dictId,
        String itemValue,
        String name,
        String dictType,
        Long parentId,
        @Nullable String description,
        @Nullable Integer sortOrder,
        String status,
        @Nullable String remarks,
        LocalDateTime createTime,
        @Nullable List<DictItemView> children
) {

    public DictItemView {
        if (children != null) {
            children = List.copyOf(children);
        }
    }

    /** 从字典项实体构造不含子节点的读模型。 */
    public static DictItemView of(DictItemEntity entity) {
        return of(entity, null);
    }

    /** 从字典项实体及子节点集合构造读模型。 */
    public static DictItemView of(DictItemEntity entity, @Nullable List<DictItemView> children) {
        return new DictItemView(
                entity.getId(),
                entity.getDictId(),
                entity.getItemValue(),
                entity.getName(),
                entity.getDictType().name(),
                entity.getParentId(),
                entity.getDescription(),
                entity.getSortOrder(),
                entity.getStatus().name(),
                entity.getRemarks(),
                entity.getCreateTime(),
                children
        );
    }
}
