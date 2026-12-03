package com.eagle.system.dictionary.application.mapper;

import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import com.eagle.system.dictionary.interfaces.dto.response.DictItemResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 字典项映射器（纯 Java 实现）。
 */
@Component
public class DictItemMapper {

    public DictItemResponse toResponse(DictItemEntity entity) {
        return toResponse(entity, null);
    }

    /**
     * 带子节点的映射：树形结构自底向上构建，调用方先递归生成 children 再传入。
     */
    public DictItemResponse toResponse(DictItemEntity entity, @Nullable List<DictItemResponse> children) {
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
