package com.eagle.system.dictionary.interfaces.dto.response;

import com.eagle.system.dictionary.application.dto.DictView;
import com.eagle.system.dictionary.domain.model.Dict;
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

    /** 从应用层字典读模型构造响应对象。 */
    public static DictResponse of(DictView view) {
        List<DictItemResponse> mappedItems = view.items() == null ? null
                : view.items().stream().map(DictItemResponse::of).toList();
        return new DictResponse(
                view.id(),
                view.dictType(),
                view.dictName(),
                view.description(),
                view.systemFlag(),
                view.status(),
                view.remarks(),
                view.createTime(),
                mappedItems);
    }

    /** 从字典实体构造响应对象。 */
    public static DictResponse of(Dict dict) {
        return new DictResponse(
                dict.getId(),
                dict.getDictType().name(),
                dict.getDictName(),
                dict.getDescription(),
                dict.getSystemFlag(),
                dict.getStatus().name(),
                dict.getRemarks(),
                dict.getCreateTime(),
                null);
    }

    /** 返回一个仅替换 items 的副本 —— 用于「先查字典、再挂载字典项」的两步组装。 */
    public DictResponse withItems(@Nullable List<DictItemResponse> newItems) {
        return new DictResponse(id, dictType, dictName, description, systemFlag,
                status, remarks, createTime, newItems);
    }
}
