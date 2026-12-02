package com.eagle.system.dictionary.interfaces.dto.response;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DictResponseTest {

    @Test
    @DisplayName("挂载字典项后，调用方修改原列表不会改写响应")
    void shouldKeepItemsSnapshotWhenCallerChangesSource() {
        var item = itemWithChildren(List.of());
        var source = new ArrayList<>(List.of(item));
        var empty = new DictResponse(1L, "status", "状态", null, null, null, null, null, null);
        var response = empty.withItems(source);
        source.clear();

        assertThat(empty.items()).isNull();
        assertThat(response.items()).containsExactly(item);
        assertThatThrownBy(() -> response.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("树形字典项持有子节点快照")
    void shouldKeepChildrenSnapshotWhenCallerChangesSource() {
        var child = itemWithChildren(List.of());
        var source = new ArrayList<>(List.of(child));
        var parent = itemWithChildren(source);
        source.clear();

        assertThat(parent.children()).containsExactly(child);
        assertThatThrownBy(() -> parent.children().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private static DictItemResponse itemWithChildren(List<DictItemResponse> children) {
        return new DictItemResponse(1L, 1L, "active", "启用", "status", null,
                null, null, null, null, null, children);
    }
}
