package com.eagle.common.dto;

import com.eagle.common.exception.DomainException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StablePageTest {
    private static final Set<String> FIELDS = Set.of("id", "name");

    @Test
    @DisplayName("保留旧页面数据与总数，追加主键避免同名记录乱序")
    void shouldKeepTotalsWhenConvertingLegacyPage() {
        var page = StablePage.request(1, 100, "name,desc", FIELDS);
        assertThat(page.getSort()).containsExactly(Sort.Order.desc("name"), Sort.Order.asc("id"));
        var legacy = new PageImpl<>(List.of("x"), page, 101);
        assertThat(StablePage.of(legacy)).isEqualTo(new StablePage<>(List.of("x"), 1, 100, 101, 2));
        assertThat(StablePage.request(0, 1, "id,asc", FIELDS).getSort()).containsExactly(Sort.Order.asc("id"));
    }

    @Test
    @DisplayName("拒绝非法页码、过大偏移和未授权排序字段")
    void shouldRejectInvalidPageWhenOutsideBounds() {
        for (int[] input : List.of(new int[]{-1, 1}, new int[]{0, 0}, new int[]{0, 101},
                new int[]{Integer.MAX_VALUE, 2})) {
            assertThatThrownBy(() -> StablePage.request(input[0], input[1], "id,asc", FIELDS))
                    .isInstanceOf(DomainException.class);
        }
        for (String sort : List.of("id", "id,desc,xx", "password,asc", "id,random", "id,", "id desc,asc")) {
            assertThatThrownBy(() -> StablePage.request(0, 20, sort, FIELDS)).isInstanceOf(DomainException.class);
        }
    }
}
