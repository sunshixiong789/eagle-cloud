# 05 · 测试、契约、可观测性与部署导航

> 上一篇：[04 · 架构规范与四大工程门禁](04-architecture-and-conventions.md) · 返回 [文档中心](../README.md)

本手册汇总日常验收命令矩阵、契约治理闭环、部署方案（Compose / Helm / Consul）、可观测性与压测运维导航。

---

## 一、研发验收命令矩阵

| 验收层级 | 命令 | 依赖环境 | 适用时机 |
|---|---|---|---|
| 单服务快检 | `./gradlew :eagle-services:{svc}:checkstyleMain :eagle-services:{svc}:test` | 纯离线 | 日常业务功能开发与缺陷修复 |
| Modulith 边界专项 | `./gradlew :eagle-services:{svc}:test --tests "*ModulithArchitectureTest"` | 纯离线 | 修改跨模块调用或 `@NamedInterface` |
| 全仓门禁 + 覆盖率 | `./gradlew build jacocoTestCoverageVerification` | 纯离线 | 修改 Starter / BOM / 公共契约 / PR 前 |
| 脚手架与构建插件 | `./gradlew -p build-logic test && ./gradlew verifyServiceTemplate verifyModuleTemplate` | 纯离线 | 修改 `build-logic` 或脚手架模板 |
| 文档与发布专项校验 | `python3 -B deploy/release/quality.py checks` | Python 3 | 修改规则文档、缓存/Outbox 约定或覆盖率基线 |
| 整仓模板导出回归 | `./gradlew verifyProjectTemplate` | 纯离线 | 修改 `ProjectTemplateExporter` 或品牌/目录结构 |
| 容器端到端冒烟 | `./gradlew :eagle-services:eagle-smoke-test:monolithSmokeTest :eagle-services:eagle-smoke-test:monolithHaSmokeTest :eagle-services:eagle-smoke-test:smokeTest` | Docker | 发版前或修改认证/多租户/网关/事件核心链路 |
| 全栈契约与双端全检 | `make api` / `make api-check` / `make check` | JDK 25 + Node 22 | 跨端接口或前后端联合变更 <!-- fullstack-line --> |
| 浏览器 E2E 与真实联调 | `make test-e2e`（MSW）/ `make dev-backend && make test-live`（真实网关） | Node 22 / Docker | 前端主流程改动或全栈联调签收 <!-- fullstack-line --> |

---

## 二、离线契约治理（零漂移闭环）

仓库维护三类离线机器契约，全部纳入默认 `test` 防漂移守护：

1. **对外 OpenAPI 3.1 与错误码真源**：
   - 位置：`docs/contracts/openapi/{auth,system}.openapi.json`、`error-codes.json`
   - 同步命令：`./gradlew updateOpenApiContracts`<!-- fullstack:start -->（全栈同步：`make api`，只读核对：`make api-check`）<!-- fullstack:end -->
   - 守卫测试：`OpenApiContractSnapshotTest`<!-- fullstack:start --> + `web/tests/openapi-contract.test.ts`<!-- fullstack:end -->
2. **跨服务集成事件契约**：
   - 位置：`docs/contracts/Account{Registered,Deleted,PhoneChanged}.json`
   - 同步命令：`./gradlew :eagle-services:eagle-auth-service:updateEventContracts`
   - 守卫测试：双侧 `IntegrationEventContractTest`
3. **跨服务同步内部 HTTP 契约（`/internal/**`）**：
   - 位置：[docs/contracts/internal/README.md](../contracts/internal/README.md) 及对应 JSON 样本
   - 守卫测试：双侧 `InternalApiContractTest` + `deploy/verification/internal_contracts.py`

---

## 三、部署方式导航

| 部署方案 | 入口文档与资产 | 说明 |
|---|---|---|
| **开发环境 Docker Compose** | [eagle-services/docker-compose.yml](../../eagle-services/docker-compose.yml) | 中间件 + 三服务一键本地联调 |
| **生产多机 Docker Compose** | [多机生产 Compose 部署手册](../../eagle-services/docs/production-compose.md) | 应用层、中间件层、自托管 PG 与 HAProxy 编排 |
| **Kubernetes Helm Chart** | [deploy/helm/README.md](../../deploy/helm/README.md) | 通用 `eagle-service` Chart、三服务 values、单体 Lite/HA 部署与灰度发布 |
| **Consul KV 与 ACL 配置** | [Consul 配置中心手册](../../eagle-services/docs/consul-config.md) | `config/{service},{profile}/data` 规范、敏感凭据注入与 ACL 权限 |
| **发布签收与回滚演练** | [deploy/release/README.md](../../deploy/release/README.md) | 单体/微服务候选包签收、镜像校验与回滚演练脚本 |

---

## 四、可观测性、压测与生产运维导航

- **端口隔离与日志规范**：`prod` Profile 自动隔离管理端口（`18080` / `18082` / `19090`），仅暴露 `health,info,prometheus`，日志统一输出 ECS JSON（含 `traceId` / `requestId`）。
- **监控与链路追踪**：通过 [eagle-services/docker-compose.observability.yml](../../eagle-services/docker-compose.observability.yml) 拉起 Prometheus + Grafana 预置看板（追加 `--profile tracing` 启用 Tempo；生产注意将 `eagle.tracing.sampling-probability` 从默认 `1.0` 调降至 `0.1` 等合理采样率）。
- **k6 压测基线**：[perf/k6/README.md](../../perf/k6/README.md) 提供网关稳态压测（`gateway-baseline.js`）、全链路灰度染色冒烟（`gray-routing-smoke.js`）与限流 429 压测（`rate-limit-stress.js`）。
- **运维、故障演练与专题验证**：
  - [生产运维与排障手册](../../deploy/operations/README.md)（含死信排查、站内信意图冲突处置、文件恢复等 SQL 与步骤）
  - [专项验证脚本集](../../deploy/verification/README.md)（成员规模诊断、Redis 兼容、存储探针、故障注入与容量验证）
  - [文件存储架构说明](../../eagle-services/docs/oss-minio.md) · [WebSocket 实时推送说明](../../eagle-services/docs/websocket.md)
