package com.eagle.system.dictionary.interfaces.dto.response;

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
}
