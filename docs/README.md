# Eagle Cloud 文档中心

本索引按**研发角色与使用阶段**组织全仓文档，将「日常开发者主线文档」与「历史架构评审/验收归档」明确分层。

---

## 按目标快速直达

### 1. 我刚接触 Eagle Cloud（推荐按顺序阅读）

1. [01 · 平台全景与架构地图](guide/01-platform-overview.md) — 定位、精确技术栈、单体/微服务双部署形态、9 个 Modulith 模块与 15 个 Starter 地图
2. [02 · 本地快速上手与排错](guide/02-quick-start.md) — 环境准备、单体 / 三服务 Compose / 本机 `bootRun` 启动路线、首请求验证与高频排错
3. [04 · 架构规范与四大工程门禁](guide/04-architecture-and-conventions.md) — DDD/Modulith 协作红线、多租户、安全认证、数据/缓存/消息铁律、Java 25 / Boot 4 / Jackson 3 避坑与门禁速查

### 2. 我要基于底座开发新产品 / 新服务 / 新功能

- [03 · 产品开发实战（从 0 到 1）](guide/03-product-development.md) — 4 种落地方式选型 + 完整多租户业务模块代码闭环
- [新建项目、微服务与业务模块指南](新建项目与模块指南.md) — `exportProjectTemplate`、`scaffoldService`、`scaffoldModule` 全量参数与验证步骤
- [Eagle Starter 集中索引](EagleStarter集中索引.md) — 15 个现役 Starter 能力矩阵、依赖拓扑、场景套餐与 `USAGE.md` 直达
- [Gradle 发布与使用指南](Gradle发布与使用指南.md) — 将 `eagle-bom`、约定插件与 Starter 发布至私服 Nexus 或本机 Maven
<!-- fullstack:start -->
- [全栈开发指南](fullstack.md) — 根目录 `Makefile`、隔离联调栈、前后端契约同步与独立发布
- [AI 低 Token API 契约索引](../web/contracts/API_INDEX.md) & [前后端契约与 AI 最佳实践](../web/docs/api-contracts-and-ai.md)
<!-- fullstack:end -->

### 3. 我要查具体服务的实现、端口与配置

| 服务 / 专题 | 文档入口 | 覆盖范围 |
|---|---|---|
| 服务模块全景地图 | [eagle-services/docs/service-modules.md](../eagle-services/docs/service-modules.md) | 9 模块依赖矩阵、跨服务契约、工程门禁与脚手架 |
| 认证授权服务 | [eagle-auth-service/README.md](../eagle-services/eagle-auth-service/README.md) | OAuth2 PKCE、6 种登录方式、账号/黑名单/Outbox 事件 |
| 系统业务服务 | [eagle-system-service/README.md](../eagle-services/eagle-system-service/README.md) | 9 模块边界、站内信业务键、角色/在线用户与 Flyway |
| API 网关服务 | [eagle-gateway-service/README.md](../eagle-services/eagle-gateway-service/README.md) | Gateway WebMVC 显式路由、Filter 顺序、租户限流与 OpenAPI 聚合 |
| 单体聚合服务 | [eagle-monolith-service/README.md](../eagle-services/eagle-monolith-service/README.md) | 单进程聚合机制、多模块 Flyway/i18n 自动发现、Lite/HA 规格与接入清单 |
| 专项能力 | [文件存储（MinIO/本地）](../eagle-services/docs/oss-minio.md) · [WebSocket（STOMP）](../eagle-services/docs/websocket.md) · [RabbitMQ 死信策略](rabbitmq-dlq-policy.md) | 暂存发布 201/202、STOMP 集群广播与 DLQ Broker 治理 |

### 4. 我要测试、部署、压测或排障

- [05 · 测试、契约、可观测性与部署导航](guide/05-deployment-and-ops.md) — 验收命令矩阵、契约治理、Docker Compose / Helm / 监控 / 压测总览
- [多机生产 Compose 部署](../eagle-services/docs/production-compose.md) · [Consul KV 配置](../eagle-services/docs/consul-config.md) · [Kubernetes Helm 部署](../deploy/helm/README.md)
- [发布签收与门禁](../deploy/release/README.md) · [生产运维与排障手册](../deploy/operations/README.md) · [专项验证脚本](../deploy/verification/README.md) · [k6 压测基线](../perf/k6/README.md)
- 离线契约资产：[docs/contracts/internal/README.md](contracts/internal/README.md)（内部 HTTP 样本）、`docs/contracts/*.json`（集成事件样本）、`docs/contracts/openapi/`（OpenAPI 3.1 与错误码真源）

### 5. 我使用 AI 编程工具协作

- **规则真源入口**：[AGENTS.md](../AGENTS.md)（兼容 Claude Code 的入口见 [CLAUDE.md](../CLAUDE.md)）
- **按需规则库**：`.agents/rules/00-core.md` ~ `09-gateway.md`
- **后端底座 Skill**：[.agents/skills/eagle-cloud/SKILL.md](../.agents/skills/eagle-cloud/SKILL.md)（涵盖 15 个 Starter 的按需 `references/*.md`）
<!-- fullstack:start -->
- **全栈与前端 Skill**：[.agents/skills/eagle-fullstack-feature/SKILL.md](../.agents/skills/eagle-fullstack-feature/SKILL.md)、[.agents/skills/eagle-contract-sync/SKILL.md](../.agents/skills/eagle-contract-sync/SKILL.md)、[.agents/skills/eagle-web-module/SKILL.md](../.agents/skills/eagle-web-module/SKILL.md) 与 [web/AGENTS.md](../web/AGENTS.md)
<!-- fullstack:end -->

### 6. 历史架构决策与演进归档（背景参考，非日常上手必读）

- [架构决策记录（ADR 0001–0013）](adr/README.md) — 平台定位、双部署、建模、边界、事务、事件、多租户、缓存、API 演进、可观测性、测试、发布与 AI 治理
- [架构评审、演进路线图与验收归档](architecture/README.md) — 多轮架构复评报告、技术债清单、生产验收标准与历史验收原始证据
