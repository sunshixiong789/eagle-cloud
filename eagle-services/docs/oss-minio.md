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
- `POST /api/files` 同步完成时返回 201。已暂存但未确认发布时返回 202，响应体沿用相同的文件 ID，`Location` 指向元数据接口。客户端应保留该 ID 并按 `Retry-After` 轮询；自动恢复期间上传者查询元数据返回 202，耗尽后返回 409。发布前其他用户查询及下载返回 404，发布后元数据查询返回 200。
- 暂存事务提交即受理。若对象写入期间租户停用或到期，发布事务持锁复核后保留任务，上传仍返回 202 和原 ID。停用期间文件不可见，恢复可写后由调度器发布。客户端收到 202 时应查询原 ID，无幂等键的再次上传属于新的请求。暂存前已不可写的租户返回 403，不产生新文件、任务或配额占用。
- 恢复任务默认每分钟扫描一次，每批最多 32 个文件，按原租户、原对象键和原始内容重试。长期存储故障会累积暂存数据。数据库容量及备份应计入这些文件内容。生产所有实例共用对象桶。存量本地卷按[迁移步骤](production-compose.md)处理。
- 下载按流读取，由响应写入方关闭输入流。软删除更新业务元数据。
- 上传安全要求见 [安全规则](../../.agents/rules/05-security.md)，服务配置见 [System 服务说明](../eagle-system-service/README.md)。

## 重试、配额和异常处置

- 上传可选 `Idempotency-Key`，使用 1 到 128 位可见 ASCII 字符，不含空格。客户端每次新上传生成一个随机键，丢失响应后重传原文件及该键。键在元数据保留期间有效，按租户、上传者、键的 SHA-256 唯一。文件名、MIME 和内容摘要必须相同。同一键命中已发布文件返回原 ID 和 201，待发布时返回同一个 ID 和 202。删除后复用或内容变化返回 409 和 40009。不传键仍按新文件处理。
- `GET /api/files/{id}/info` 在最后一次恢复租约到期前返回 202 与 `Retry-After`。达到 8 次并且最后的 5 分钟租约到期后返回 409 和 40010，停止轮询，联系平台运维。Prometheus 按共享库积压触发告警，接入 [Alertmanager](../../deploy/verification/README.md#文件恢复告警) 后由其负责重试、去重和恢复通知。按[操作手册](../../deploy/operations/README.md)复核工单。最后发布仍要确认租户可写。
- 暂时停用或申请关闭中的任务延期 5 分钟且不增加恢复次数。租户永久关闭时，下次认领或发布会在事务内标记 `retained_at` 并留存一条 `RETAINED`。已标记的行退出扫描，禁止重新入队。原始载荷、对象及配额保留，按数据留存工单处置。升级时先迁移数据库，再替换所有恢复实例。
- 默认单文件 8 MiB，System、单体和 Gateway 统一使用 `EAGLE_FILE_MAX_SIZE_MB`，可显式指定 1–50。Servlet 将 multipart 内容落临时盘，整请求上限 52 MiB。入口代理需允许至少业务上限加 2 MiB 的表单开销，并校准超限的 413、业务码 40003 与请求标识。旧安装显式配置 50 时应先核对堆、临时卷和数据库暂存容量。单实例限制同时读取的载荷预算为 48 个近似 MiB 单位，单个大文件最多独占全部名额；每租户最多 4 个同步上传。该预算不包含 ORM 副本、后台重放或网关缓冲。
- 租户默认逻辑额度 1024 MiB，配置 `EAGLE_FILE_TENANT_QUOTA_MB`。预留事务持有目标租户排他锁，已发布和待恢复文件都计入，重试命中不重复计量。软删除释放逻辑配额，物理对象按留存策略处理。额度不足为 409 和 40011，上传并发已满为 409 和 40013。物理空间需单独监控。
- 下载先在只读事务内解析可见范围和对象定位快照，再释放连接打开流。完成授权的下载可在并发软删除后读完，新请求返回 404。MinIO 连接、写、读超时分别为 2、10、5 秒，读超时按网络读取间隔计算。用 `python3 -B deploy/verification/storage_probe.py` 在构建 System 可执行包后验证慢首包与截断。
