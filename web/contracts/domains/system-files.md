# SYSTEM · 文件管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `upload` | `POST /system/api/files` | 上传文件 | authenticated | risk:write, idempotent(Idempotency-Key) | multipart(UploadForm) → 201 FileMetadataResponse / 202 FileMetadataResponse | `FILE_EMPTY(40002)`, `FILE_TOO_LARGE(40003)`, `UNSUPPORTED_FILE_TYPE(40004)`, `INVALID_FILE_NAME(40005)`, `FILE_UPLOAD_FAILED(40006)`, `KEY_CONFLICT(40009)`, `RECOVERY_EXHAUSTED(40010)`, `STORAGE_QUOTA(40011)` |
| `inventoryApiFilesExport` | `GET /system/api/files/export` | 分页查询或导出文件清单 | authenticated | risk:read, paged(0-based) | query(page, size, sort) → StablePageFileMetadataResponse | — |
| `inventoryApiFilesPage` | `GET /system/api/files/page` | 分页查询或导出文件清单 | authenticated | risk:read, paged(0-based) | query(page, size, sort) → StablePageFileMetadataResponse | — |
| `download` | `GET /system/api/files/{id}` | 下载文件 | authenticated | risk:read | — → void | `FILE_NOT_FOUND(40001)`, `FILE_DOWNLOAD_FAILED(40007)` |
| `delete` | `DELETE /system/api/files/{id}` | 删除文件（软删除） | authenticated | risk:destructive | — → 204 void | `FILE_NOT_FOUND(40001)`, `FILE_ACCESS_DENIED(40008)` |
| `info` | `GET /system/api/files/{id}/info` | 查询文件元数据 | authenticated | risk:read | — → 200 FileMetadataResponse / 202 FileMetadataResponse | `FILE_NOT_FOUND(40001)`, `RECOVERY_EXHAUSTED(40010)` |
