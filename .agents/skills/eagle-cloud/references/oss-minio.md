---
name: eagle-oss-minio
description: Use when implementing file storage (MinIO or local) in Eagle System, including FileStoragePort, bucket and object key design, and upload validation.
---

# Eagle System 文件存储

`system.file` 提供 `/api/files` 的上传、流式下载、元数据查询和软删除。应用层通过 `FileStoragePort` 读写文件内容，适配器位于 `file.infrastructure.storage`。System 直接依赖 MinIO SDK，BOM 管理其版本。

## 配置

| 配置 | 说明 |
|---|---|
| `eagle.storage.type` | `local`（默认）或 `minio` |
| `eagle.storage.local.base-path` | 本地文件存储根目录 |
| `eagle.storage.local.url-prefix` | 本地适配器返回的 URL 前缀 |
| `eagle.storage.minio.endpoint` | MinIO 服务地址，默认 `http://localhost:9000` |
| `eagle.storage.minio.access-key` / `secret-key` | 通过环境配置或 Secret 注入 |
| `eagle.file.bucket` | 新上传文件使用的 bucket |
| `eagle.file.max-size-mb` / `allowed-extensions` | 上传大小和扩展名限制 |

## 对象与业务文件

- 新对象键使用 `{userId}/{yyyy/MM/dd}/{uuid}.{ext}`。下载存量文件时，以元数据中保存的 bucket 和对象键为准。
- `FileStoragePort` 由 `LocalFileStorage`（`base-path/bucket/objectKey` 落盘）与 `MinioFileStorage`（上传后返回七天有效预签名 GET URL）实现；上传失败抛出 `FILE_UPLOAD_ERROR` 对应 `ServiceException`，文件不存在抛出 `FILE_NOT_FOUND` 对应 `NotFoundException`。
- 下载按流读取，由响应写入方关闭输入流。软删除更新业务元数据。
- 上传安全要求见 [安全规则](../../../rules/05-security.md)，服务配置见 [System 服务说明](../../../../eagle-services/eagle-system-service/README.md)。
