package com.eagle.system.dictionary.interfaces.dto.response;

import com.eagle.system.dictionary.application.dto.DictItemView;
import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 字典项响应
 * <p>
 * {@code children} 为树形结构的子节点：构建时必须先递归生成子节点，再构造父节点
 * （record 不可变，无法先建空节点再回填）。
 */
public record DictItemResponse(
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
        @Nullable List<DictItemResponse> children
) {
    public DictItemResponse {
        if (children != null) {
            children = List.copyOf(children);
        }
    }

    /** 从应用层字典项读模型构造响应对象。 */
    public static DictItemResponse of(DictItemView view) {
        List<DictItemResponse> mappedChildren = view.children() == null ? null
                : view.children().stream().map(DictItemResponse::of).toList();
        return new DictItemResponse(
                view.id(),
                view.dictId(),
                view.itemValue(),
                view.name(),
                view.dictType(),
                view.parentId(),
                view.description(),
                view.sortOrder(),
                view.status(),
                view.remarks(),
                view.createTime(),
                mappedChildren);
    }

    /** 从字典项实体构造不含子节点的响应对象。 */
    public static DictItemResponse of(DictItemEntity entity) {
        return of(entity, null);
    }

    /** 带子节点的映射：树形结构自底向上构建，调用方先递归生成 children 再传入。 */
    public static DictItemResponse of(DictItemEntity entity, @Nullable List<DictItemResponse> children) {
        return new DictItemResponse(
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
                children);
    }
}
