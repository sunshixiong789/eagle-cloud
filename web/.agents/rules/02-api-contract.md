# 02 · 后端契约与 HTTP / Mock 规范

- **零包装响应**：对齐 `eagle-cloud` 后端，2xx 直接返回业务 JSON（204 返回 `undefined`），禁止假设 `ApiResult` 包装层。
- **分页换算**：后端 Spring Data `Page<T>` 页码从 0 开始，前端一律通过 `toSpringPageQuery` / `fromSpringPage` 或 `<EagleTable>` 完成 0-based 与 AntD 1-based 自动换算。
- **自动透传头**：`httpClient` 自动附加 `Authorization`、`Accept-Language` 与 W3C `traceparent`；幂等写操作（如文件上传、防重提交）传入 `idempotencyKey: true` 或复用已有键（对应 OpenAPI `x-eagle-idempotent`）。
- **文件上传契约（对齐 `oss-minio.md`）**：
  - 上传统一使用 `fileApi.uploadAndAwaitPublish` 或 `<EagleUpload>`，正确处理 `201` 同步发布与 `202` 暂存态按 `Retry-After` 轮询；遇到 `409`（`EAGLE_ERROR_CODE.RECOVERY_EXHAUSTED` / `40010`）必须立即停止轮询。
- **离线单一真源与 AI 低 Token 检索**：
  - 后端通过 `./gradlew updateOpenApiContracts` 离线导出 `docs/contracts/openapi/{auth,system}.openapi.json` 与 `error-codes.json`（含 `x-eagle-auth`、`x-eagle-idempotent`、`x-eagle-pagination`、`x-eagle-errors`、`x-eagle-risk` 与 JSpecify `@Nullable` 精准可空性），并由后端 `OpenApiContractSnapshotTest` 守护零漂移。
  - 前端通过 `pnpm gen:api`（本地快照）、`pnpm gen:api --from-backend`<!-- monorepo-only:start -->（从 `../docs/contracts/openapi` 同步）<!-- monorepo-only:end -->或 `pnpm gen:api --from-gateway`（联调比对）生成：
    - `packages/contracts/src/generated/{auth,system}.d.ts` 与 `error-codes.ts`（唯一 TS 契约产物，由 `@eagle/api-sdk` 统一重导出）
    - 低 Token AI 导航索引 `contracts/API_INDEX.md` 与 `contracts/domains/*.md`
    - 可发布静态契约包 `packages/contracts`（`@eagle/contracts`）
  - **AI 接入新接口时**：先读 `contracts/API_INDEX.md` 定位域文档，再按需查阅 `generated/*.d.ts` 中的对应 Schema；**严禁**手工抄写后端 DTO `interface`，统一从 `AuthSchemas` / `SystemSchemas` 派生类型，并通过 `systemContractClient` / `authContractClient` 发起强类型请求。
  - **错误码常量化**：禁止硬编码业务错误码魔法数字，统一从 `@eagle/api-sdk` 引入 `EAGLE_ERROR_CODE` 与 `findEagleErrorMeta`。
  - **表单 Zod 契约锁**：绑定后端写接口的表单规则优先使用 `createContractZodRules<TRequest>()({ ... })`，让字段名与类型变更在 `pnpm typecheck` 阶段立刻暴露。
- **纯净 SDK + 契约化 MSW Mock**：
  - 严禁在 `packages/api-sdk` 中编写 `if (mockMode)` 硬编码分支；`@eagle/api-sdk` 仅承载平台公共域契约，垂直业务域私有接口内聚在各自 `modules/<domain>/src/features/`；所有开发演示与测试 Mock 统一维护在 `packages/mocks`（`@eagle/mocks`）。
  - MSW Handler 响应必须标注派生 DTO 类型并由 `tests/openapi-contract.test.ts` 对照 OpenAPI 3.1 Schema 自动校验；CI 门禁需同时执行 `pnpm gen:api --check`。
