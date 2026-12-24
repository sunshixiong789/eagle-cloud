# SYSTEM · 字典管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `queryDict` | `GET /system/dicts` | 查询字典列表 | authenticated | risk:read, paged(0-based) | query(page, size, sort) → PageDictResponse | — |
| `createDict` | `POST /system/dicts` | 创建字典 | platformAdmin | risk:write | CreateDictRequest → DictResponse | `DICT_TYPE_INVALID(20010)` |
| `getDictByType` | `GET /system/dicts/type/{dictType}` | 根据类型查询字典 | authenticated | risk:read | — → DictResponse | `DICT_NOT_FOUND(20004)` |
| `getDictByTypes` | `GET /system/dicts/types` | 批量查询字典 | authenticated | risk:read | query(dictTypes) → DictResponse[] | — |
| `queryDictItems` | `GET /system/dicts/{dictId}/items` | 查询字典项列表 | authenticated | risk:read | — → DictItemResponse[] | — |
| `createDictItem` | `POST /system/dicts/{dictId}/items` | 创建字典项 | platformAdmin | risk:write | CreateDictItemRequest → DictItemResponse | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)` |
| `getDictItemById` | `GET /system/dicts/{dictId}/items/{itemId}` | 查询字典项详情 | authenticated | risk:read | — → DictItemResponse | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)` |
| `updateDictItem` | `PUT /system/dicts/{dictId}/items/{itemId}` | 更新字典项 | platformAdmin | risk:write | UpdateDictItemRequest → DictItemResponse | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)` |
| `deleteDictItem` | `DELETE /system/dicts/{dictId}/items/{itemId}` | 删除字典项 | platformAdmin | risk:destructive | — → 204 void | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)`, `DICT_ITEM_HAS_CHILDREN(20011)` |
| `activateDictItem` | `PATCH /system/dicts/{dictId}/items/{itemId}/activate` | 启用字典项 | platformAdmin | risk:write | — → 204 void | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)` |
| `deactivateDictItem` | `PATCH /system/dicts/{dictId}/items/{itemId}/deactivate` | 禁用字典项 | platformAdmin | risk:write | — → 204 void | `DICT_NOT_FOUND(20004)`, `DICT_ITEM_NOT_FOUND(20009)` |
| `getDictById` | `GET /system/dicts/{id}` | 查询字典详情 | authenticated | risk:read | — → DictResponse | `DICT_NOT_FOUND(20004)` |
| `updateDict` | `PUT /system/dicts/{id}` | 更新字典 | platformAdmin | risk:write | UpdateDictRequest → DictResponse | `DICT_NOT_FOUND(20004)` |
| `deleteDict` | `DELETE /system/dicts/{id}` | 删除字典 | platformAdmin | risk:destructive | — → 204 void | `DICT_NOT_FOUND(20004)` |
| `activateDict` | `PATCH /system/dicts/{id}/activate` | 启用字典 | platformAdmin | risk:write | — → 204 void | `DICT_NOT_FOUND(20004)` |
| `deactivateDict` | `PATCH /system/dicts/{id}/deactivate` | 禁用字典 | platformAdmin | risk:write | — → 204 void | `DICT_NOT_FOUND(20004)` |
