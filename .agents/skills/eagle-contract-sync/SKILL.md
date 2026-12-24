---
name: eagle-contract-sync
description: 修改 Auth 或 System 的 Controller、请求响应 DTO、权限、ErrorCode、生成器或 SDK 时，离线同步 OpenAPI 并定位跨端漂移。
---

# 契约同步

1. 从 `web/contracts/API_INDEX.md` 和 `web/contracts/domains/` 定位业务端点，查对应 Java 源码及现有调用方。确认空值、分页、网关路径、鉴权、幂等与错误码。先检查本地是否已有未提交快照改动。
2. 在仓库根运行 `make api`。它先执行 `./gradlew updateOpenApiContracts`，再执行 `pnpm --dir web gen:api --from-backend`。检查 `docs/contracts/openapi/` 与 `web/{contracts,packages/api-sdk/src/generated,packages/contracts}` 差异。意外变化先查定义或生成器，禁止手改生成结果。
3. 修正调用、错误提示、表单和 MSW，补契约及交互测试。运行 `make api-check` 比较两端快照与衍生产物，再用 `make check` 覆盖 Java 快照测试、TypeScript 和构建。独立前端模板用 `pnpm gen:api --check`，它只校验模板本地快照。
4. 随同业务修改提交相关定义、快照和生成文件。不要把运行中网关的环境特有配置写回权威快照。
