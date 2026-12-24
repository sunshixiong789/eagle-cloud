---
name: eagle-fullstack-feature
description: 在 Eagle Cloud 开发或排查涉及 Java 服务、网关与 React 页面的一项业务行为时使用。负责定位模块、协调契约、联调及验收。
---

# 全栈业务任务

## 执行流程

1. 在仓库根明确用户角色、操作、可见结果、失败和越权场景。查根与目标目录的 `AGENTS.md`。按需读 `web/contracts/API_INDEX.md` 中对应域、Controller、已有 SDK 和页面调用，记录真实路由与网关前缀。后端服务与 UI 切片不必一一对应。
2. 沿相邻实现完成聚合、用例、适配器、接口和必要迁移。检查租户隔离、审计、幂等和兼容性。后端必须独立授权。补正常、失败和无权限测试；不调整无关领域。
3. 接口变化按同级 `eagle-contract-sync/SKILL.md` 同步，核对客户端调用与分页、授权、错误语义。保持老版本客户端可独立部署。
4. 在 `web/` 按 `web/.agents/skills/eagle-web-module/SKILL.md` 和 `web/.agents/rules/06-feature-dod-checklist.md` 实现页面。检查路由、按钮权限、查询缓存隔离、加载/空/异常状态、双语及表单校验。补 MSW 和切片交互测试。
5. 根目录运行 `make check`；关键流程执行 `make test-e2e`。按 `docs/fullstack.md` 启动隔离后端，执行 `make test-live` 及本次功能的真实验收。报告通过数、跳过项和未覆盖风险。遵守根目录的提交规则，不推送。

## 跨端协议速查（避免前后端认知漂移）

| 维 度 | 权威约定 |
| --- | --- |
| **Gateway 路由前缀** | `eagle-auth-service` 直通路径：`/accounts/**`、`/sms/**`、`/oauth2/**`、`/login/**`、`/userinfo`、`/connect/**`（不加 `/auth` 前缀）；其余 auth 端点走 `/auth/**`；`eagle-system-service` 全部走 `/system/**`。 |
| **响应与分页格式** | 后端零 `ApiResult` 包装（2xx 直接返回 JSON，204 无响应体）；Spring Data `Page` / `StablePage` 均为 0-based，前端统一经 `toSpringPageQuery` / `<EagleTable>` 换算。 |
| **认证与多租户** | OAuth2 授权码 + PKCE（Token 仅存内存/安全会话，禁止 `localStorage` 或 URL query）；切换租户必须走 `POST /oauth2/token`（`grant_type=tenant_switch`）重签 JWT，禁止普通用户主动传 `X-Tenant-Id`（触发 `403` / `17002`）。 |
| **角色权限映射** | 前端合法角色白名单：`super_admin`、`admin`、`operator`、`user`、`auditor`；`x-eagle-auth.platformAdmin=true` 对应多租户 `super_admin`（单租户兼容 `admin`），公开匿名端点标 `x-eagle-auth.public=true`。 |
| **文件上传与幂等** | `POST /system/api/files` 支持 `Idempotency-Key`；返回 `201` 为同步发布，`202` 为暂存态需按 `Retry-After` 轮询 `GET /system/api/files/{id}/info`，遇 `409`（`RECOVERY_EXHAUSTED` / `40010`）立即停止。 |
| **实时推送（STOMP）** | 走 `eagle-system-service` 的 `realtime` 模块经 Gateway 代理，前端统一通过 `@eagle/core/realtime` 订阅，禁止业务域自建第二套 WebSocket 通道。 |
| **命令工作目录** | 根目录统一使用 `make api` / `make api-check` / `make check` / `make test-web` 或 `pnpm --dir web <cmd>`；禁止手改 `docs/contracts/openapi/`、`web/contracts/` 与 `web/packages/contracts/src/generated/`。 |
