# Eagle System 文件存储

`system.file` 提供 `/api/files` 的上传、流式下载、元数据查询和软删除。应用层通过 `FileStoragePort` 读写文件内容，适配器位于 `file.infrastructure.storage`。System 直接依赖 MinIO SDK，BOM 管理其版本。

## 配置

| 配置 | 说明 |
|---|---|
| `eagle.storage.type` | 独立 System 的 `prod` 只允许 `minio`，开发环境默认 `local` |
| `eagle.storage.local.base-path` | 本地文件存储根目录 |
| `eagle.storage.local.url-prefix` | 本地适配器返回的 URL 前缀 |
| `eagle.storage.minio.endpoint` | 生产显式配置 MinIO 服务地址，开发默认 `http://localhost:9000` |
| `eagle.storage.minio.access-key` / `secret-key` | 通过环境配置或 Secret 注入 |
| `eagle.file.bucket` | 新上传文件使用的 bucket |
| `eagle.file.max-size-mb` / `allowed-extensions` | 上传大小和扩展名限制 |

## 对象与业务文件

- 新对象键使用 `{userId}/{yyyy/MM/dd}/{uuid}.{ext}`。下载存量文件时，以元数据中保存的 bucket 和对象键为准。
- `FileStoragePort` 由 `LocalFileStorage`（`base-path/bucket/objectKey` 落盘）与 `MinioFileStorage`（上传后返回七天有效预签名 GET URL）实现；上传失败抛出 `FILE_UPLOAD_ERROR` 对应 `ServiceException`，文件不存在抛出 `FILE_NOT_FOUND` 对应 `NotFoundException`。
- 上传先在一个数据库事务中保留文件 ID 和对象键，并将文件内容写入 `sys_pending_file_upload`。写入对象存储成功后，在另一个事务中发布元数据并删除暂存内容。历史文件直接可读。部署前先执行对应 Flyway 迁移。
- `POST /api/files` 同步完成时返回 201。已暂存但未确认发布时返回 202，响应体沿用相同的文件 ID，`Location` 指向元数据接口。客户端应保留该 ID 并按 `Retry-After` 轮询；发布前上传者查询元数据返回 202，其他用户查询及下载返回 404；发布后元数据查询返回 200。
- 恢复任务默认每分钟扫描一次，每批最多 32 个文件，按原租户、原对象键和原始内容重试。长期存储故障会累积暂存数据。数据库容量及备份应计入这些文件内容。生产所有实例共用对象桶。存量本地卷按[迁移步骤](production-compose.md)处理。
- 下载按流读取，由响应写入方关闭输入流。软删除更新业务元数据。
- 上传安全要求见 [安全规则](../../.agents/rules/05-security.md)，服务配置见 [System 服务说明](../eagle-system-service/README.md)。
