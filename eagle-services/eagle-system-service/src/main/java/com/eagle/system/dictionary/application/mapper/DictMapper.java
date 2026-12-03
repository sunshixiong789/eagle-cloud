package com.eagle.system.dictionary.application.mapper;

import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.interfaces.dto.response.DictResponse;
import org.springframework.stereotype.Component;

/**
 * 字典映射器（纯 Java 实现）。
 */
@Component
public class DictMapper {

    public DictResponse toResponse(Dict dict) {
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
}
