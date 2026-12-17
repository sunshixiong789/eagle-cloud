package com.eagle.common.dto;

import com.eagle.common.exception.codes.CommonErrorCode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Set;

/** 对外分页从零开始，排序同值时按主键稳定翻页。 */
public record StablePage<T>(List<T> items, int page, int size, long total, int totalPages) {
    public static <T> StablePage<T> of(Page<T> source) {
        return new StablePage<>(source.toList(), source.getNumber(), source.getSize(),
                source.getTotalElements(), source.getTotalPages());
    }

    public static PageRequest request(int page, int size, String sort, Set<String> fields) {
        String[] parts = sort.split(",", -1);
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE
                || parts.length != 2 || !fields.contains(parts[0])
                || !Set.of("asc", "desc").contains(parts[1])) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        Sort order = Sort.by(Sort.Direction.fromString(parts[1]), parts[0]);
        return PageRequest.of(page, size, "id".equals(parts[0]) ? order : order.and(Sort.by("id")));
    }
}
