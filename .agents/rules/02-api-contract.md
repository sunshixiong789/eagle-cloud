# 02 · 后端契约与 HTTP / Mock 规范

- **零包装响应**：对齐 `eagle-cloud` 后端，2xx 直接返回业务 JSON（204 返回 `undefined`），禁止假设 `ApiResult` 包装层。
- **分页换算**：后端 Spring Data `Page<T>` 页码从 0 开始，前端一律通过 `toSpringPageQuery` / `fromSpringPage` 或 `<EagleTable>` 完成 0-based 与 AntD 1-based 自动换算。
- **自动透传头**：`httpClient` 自动附加 `Authorization`、`Accept-Language` 与 W3C `traceparent`；幂等写操作（如文件上传、防重提交）传入 `idempotencyKey: true` 或复用已有键。
- **文件上传契约（对齐 `oss-minio.md`）**：
  - 上传统一使用 `fileApi.uploadAndAwaitPublish` 或 `<EagleUpload>`，正确处理 `201` 同步发布与 `202` 暂存态按 `Retry-After` 轮询；遇到 `409` (`40010`) 必须立即停止轮询。
- **纯净 SDK + MSW Mock**：严禁在 `packages/api-sdk` 中编写 `if (mockMode)` 硬编码分支；`@eagle/api-sdk` 仅承载平台公共域契约，垂直业务域私有接口内聚在各自 `modules/<domain>/src/features/`；所有开发演示与测试 Mock 统一维护在 `packages/mocks`（`@eagle/mocks`）。
- **OpenAPI 同步**：后端接口变更后执行 `pnpm gen:api` 更新 `packages/api-sdk/src/generated/*.d.ts`。
