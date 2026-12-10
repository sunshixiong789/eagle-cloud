package com.eagle.system.dictionary.domain.model;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.dictionary.domain.model.entity.DictItemEntity;
import com.eagle.system.dictionary.domain.model.enums.DictStatus;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.domain.model.enums.DictErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DictTest {

    @Nested
    @DisplayName("create")
    class Create {

        @Test
        @DisplayName("应创建")
        void shouldCreate() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", "状态字典", "备注");
            assertEquals(DictType.USER_STATUS, dict.getDictType());
            assertEquals("用户状态", dict.getDictName());
            assertEquals(DictStatus.ACTIVE, dict.getStatus());
            assertFalse(dict.isSystem());
            assertTrue(dict.getDictItems().isEmpty());
        }
    }

    @Nested
    @DisplayName("updateInfo")
    class UpdateInfo {

        @Test
        @DisplayName("应更新非null")
        void shouldUpdateNonNull() {
            Dict dict = Dict.create(DictType.USER_STATUS, "旧", "旧描述", "旧备注");
            dict.updateInfo("新", null, "新备注");
            assertEquals("新", dict.getDictName());
            assertEquals("旧描述", dict.getDescription());
            assertEquals("新备注", dict.getRemarks());
        }

        @Test
        @DisplayName("仅更新描述时保留字典名称和备注")
        void shouldKeepNameAndRemarksWhenOnlyDescriptionChanges() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", "旧描述", "原备注");
            dict.updateInfo(null, "新描述", null);
            assertEquals("用户状态", dict.getDictName());
            assertEquals("新描述", dict.getDescription());
            assertEquals("原备注", dict.getRemarks());
        }
    }

    @Nested
    @DisplayName("addItem / findItemById / removeItemById")
    class ItemLifecycle {

        @Test
        @DisplayName("应添加并查找")
        void shouldAddAndFind() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            DictItemEntity item = dict.addItem("ACTIVE", "已激活", 0L, "desc", 1, null);
            ReflectionTestUtils.setField(item, "id", 42L);
            assertNotNull(item);
            assertEquals(1, dict.getDictItems().size());
            assertEquals(item, dict.findItemById(42L));
        }

        @Test
        @DisplayName("父项不属于当前字典时拒绝添加子项")
        void shouldRejectChildWhenParentIsOutsideDictionary() {
            Dict dict = Dict.create(DictType.USER_STATUS, "状态", null, null);
            assertThrows(NotFoundException.class, () -> dict.addItem("child", "子项", 42L, null, 0, null));
            assertTrue(dict.getDictItems().isEmpty());
        }

        @Test
        @DisplayName("父项有子项时拒绝删除，移除叶子后可删除父项")
        void shouldProtectParentWhenChildrenExist() {
            Dict dict = Dict.create(DictType.USER_STATUS, "状态", null, null);
            var parent = dict.addItem("parent", "父项", null, null, 0, null);
            ReflectionTestUtils.setField(parent, "id", 7L);
            var child = dict.addItem("child", "子项", 7L, null, 0, null);
            ReflectionTestUtils.setField(child, "id", 8L);
            AppException ex = assertThrows(AppException.class, () -> dict.removeItemById(7L));
            assertEquals(DictErrorCode.DICT_ITEM_HAS_CHILDREN, ex.getErrorCode());
            assertEquals(2, dict.getDictItems().size());
            dict.removeItemById(8L);
            dict.removeItemById(7L);
            assertTrue(dict.getDictItems().isEmpty());
        }

        @Test
        @DisplayName("应移除Item")
        void shouldRemoveItem() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            DictItemEntity item = dict.addItem("V", "L", 0L, null, 1, null);
            ReflectionTestUtils.setField(item, "id", 7L);
            dict.removeItemById(7L);
            assertTrue(dict.getDictItems().isEmpty());
        }

        @Test
        @DisplayName("Item缺失时应抛出")
        void shouldThrowWhenItemMissing() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            AppException ex = assertThrows(NotFoundException.class, () -> dict.findItemById(999L));
            assertEquals(DictErrorCode.DICT_ITEM_NOT_FOUND, ex.getErrorCode());
        }

        @Test
        @DisplayName("应通过聚合根更新、停用与激活字典项")
        void shouldUpdateAndToggleItemThroughAggregate() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            DictItemEntity item = dict.addItem("V", "L", 0L, null, 1, null);
            ReflectionTestUtils.setField(item, "id", 11L);

            DictItemEntity updated = dict.updateItem(11L, "NEW_V", "新标签", "说明", 9, "备注");
            assertEquals("NEW_V", updated.getItemValue());
            assertEquals("新标签", updated.getName());
            assertEquals(9, updated.getSortOrder());

            dict.deactivateItem(11L);
            assertEquals(DictStatus.INACTIVE, updated.getStatus());

            dict.activateItem(11L);
            assertEquals(DictStatus.ACTIVE, updated.getStatus());
        }

        @Test
        @DisplayName("getDictItems 应返回不可修改视图")
        void shouldReturnUnmodifiableDictItems() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            DictItemEntity item = dict.addItem("V", "L", 0L, null, 1, null);
            assertThrows(UnsupportedOperationException.class, () -> dict.getDictItems().add(item));
            assertThrows(UnsupportedOperationException.class, () -> dict.getDictItems().clear());
        }
    }

    @Nested
    @DisplayName("activate / deactivate")
    class ActivateDeactivate {

        @Test
        @DisplayName("应切换")
        void shouldToggle() {
            Dict dict = Dict.create(DictType.USER_STATUS, "用户状态", null, null);
            dict.deactivate();
            assertEquals(DictStatus.INACTIVE, dict.getStatus());
            dict.activate();
            assertEquals(DictStatus.ACTIVE, dict.getStatus());
        }
    }

    @Nested
    @DisplayName("DictItemEntity")
    class DictItemEntityTests {

        @Test
        @DisplayName("使用默认时应创建Item")
        void shouldCreateItemWithDefaults() {
            DictItemEntity item = DictItemEntity.create(1L, "V", "L", DictType.USER_STATUS,
                    null, "d", 5, "r");
            assertEquals(0L, item.getParentId());
            assertEquals(DictStatus.ACTIVE, item.getStatus());
            assertEquals("V", item.getItemValue());
        }

        @Test
        @DisplayName("应更新非null")
        void shouldUpdateNonNull() {
            DictItemEntity item = DictItemEntity.create(1L, "V", "L", DictType.USER_STATUS,
                    null, "d", 5, "r");
            item.updateInfo(null, "newLabel", null, 99, null);
            assertEquals("V", item.getItemValue());
            assertEquals("newLabel", item.getName());
            assertEquals("d", item.getDescription());
            assertEquals(99, item.getSortOrder());
            assertEquals("r", item.getRemarks());
        }

        @Test
        @DisplayName("更新字典项的值、描述和备注时保留标签和排序")
        void shouldKeepLabelAndSortOrderWhenUpdatingItemDetails() {
            DictItemEntity item = DictItemEntity.create(1L, "OLD", "已激活", DictType.USER_STATUS,
                    null, "旧描述", 5, "旧备注");
            item.updateInfo("ACTIVE", null, "新描述", null, "新备注");
            assertEquals("ACTIVE", item.getItemValue());
            assertEquals("已激活", item.getName());
            assertEquals("新描述", item.getDescription());
            assertEquals(5, item.getSortOrder());
            assertEquals("新备注", item.getRemarks());
        }

        @Test
        @DisplayName("应切换状态")
        void shouldToggleStatus() {
            DictItemEntity item = DictItemEntity.create(1L, "V", "L", DictType.USER_STATUS,
                    0L, null, 1, null);
            item.deactivate();
            assertEquals(DictStatus.INACTIVE, item.getStatus());
            item.activate();
            assertEquals(DictStatus.ACTIVE, item.getStatus());
        }
    }

    @Nested
    @DisplayName("按编码查找字典类型")
    class TypeLookup {

        @Test
        @DisplayName("user_status 编码对应用户状态类型")
        void shouldResolveUserStatusCode() {
            assertEquals(DictType.USER_STATUS, DictType.fromCode("user_status"));
        }

        @Test
        @DisplayName("未知编码返回字典类型无效错误")
        void shouldRejectUnknownTypeCode() {
            DomainException ex = assertThrows(DomainException.class, () -> DictType.fromCode("unknown"));
            assertEquals(DictErrorCode.DICT_TYPE_INVALID, ex.getErrorCode());
        }
    }
}
