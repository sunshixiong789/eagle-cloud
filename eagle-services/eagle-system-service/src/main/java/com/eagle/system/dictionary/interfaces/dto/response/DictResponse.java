package com.eagle.system.dictionary.interfaces.dto.response;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 字典响应
 *
 * @param items 字典项列表（仅按类型查询时返回）
 * @author sunshixiong
 */
public record DictResponse(
        Long id,
        String dictType,
        String dictName,
        @Nullable String description,
        Boolean systemFlag,
        String status,
        @Nullable String remarks,
        LocalDateTime createTime,
        @Nullable List<DictItemResponse> items
) {

    public DictResponse {
        if (items != null) {
            items = List.copyOf(items);
        }
    }

    /** 返回一个仅替换 items 的副本 —— 用于「先查字典、再挂载字典项」的两步组装。 */
    public DictResponse withItems(@Nullable List<DictItemResponse> newItems) {
        return new DictResponse(id, dictType, dictName, description, systemFlag,
                status, remarks, createTime, newItems);
    }
}
