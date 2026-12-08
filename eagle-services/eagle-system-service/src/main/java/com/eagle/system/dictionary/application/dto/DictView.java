package com.eagle.system.dictionary.application.dto;

import com.eagle.system.dictionary.domain.model.Dict;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 字典读模型（用于应用层缓存与控制器响应映射）。
 */
public record DictView(
        Long id,
        String dictType,
        String dictName,
        @Nullable String description,
        Boolean systemFlag,
        String status,
        @Nullable String remarks,
        LocalDateTime createTime,
        @Nullable List<DictItemView> items
) {

    public DictView {
        if (items != null) {
            items = List.copyOf(items);
        }
    }

    /** 从字典实体构造读模型。 */
    public static DictView of(Dict dict) {
        return new DictView(
                dict.getId(),
                dict.getDictType().name(),
                dict.getDictName(),
                dict.getDescription(),
                dict.getSystemFlag(),
                dict.getStatus().name(),
                dict.getRemarks(),
                dict.getCreateTime(),
                null
        );
    }

    /** 返回挂载字典项树的新副本。 */
    public DictView withItems(@Nullable List<DictItemView> newItems) {
        return new DictView(id, dictType, dictName, description, systemFlag,
                status, remarks, createTime, newItems);
    }
}
