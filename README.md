# Eagle Cloud

> 企业级 **DDD + 六边形架构 + Spring Modulith** 平台底座（`2.0.0-SNAPSHOT`）—— 纯 Servlet + Java 25 虚拟线程运行模型，支持**单体聚合（Lite / HA）**与**三服务微服务**双部署形态，并预置整仓换标导出、微服务脚手架与离线契约治理。

<!-- fullstack:start -->
> **全栈仓库入口**：本仓库融合了根目录的 Java 后端底座与 [web/ 前端 Monorepo](web/README.md)（React 19 + Rsbuild + Module Federation 2.0 + Ant Design v6 + Tailwind v4）。两端保持独立构建、发布与模板导出，共享离线 OpenAPI 3.1 契约与 Git 提交历史。
> - 前端独立预览（MSW）：`make install-web && make dev-web`
> - 全栈真实网关启动：`make dev`（停止：`make stop`）
> - 跨端契约同步与全检：`make api` / `make check`（详见 [docs/fullstack.md](docs/fullstack.md)）
<!-- fullstack:end -->

---

## 核心技术基线

| 维度 | 基线选型 | 说明 |
|---|---|---|
| **运行时与框架** | Java 25 · Spring Boot `4.2.0` · Spring Cloud `2026.0.0` · Spring Modulith `2.2.0` | 纯 Servlet + Java 25 虚拟线程（禁用 WebFlux / Reactor），Jackson 3（`tools.jackson.*`），Hibernate 7.4.x |
| **数据与中间件** | PostgreSQL 16 · Redis（Redisson `4.8.0`）· RabbitMQ · Consul · MinIO `9.0.4` · XXL-JOB `3.5.0` | 业务共享快照由 Redisson 承载，Caffeine 仅限网关局部治理；Flyway 管理 Schema（`ddl-auto: validate`） |
| **安全与一致性** | Spring Authorization Server（OAuth2 PKCE / 短信 / 微信 / Apple）· Namastack Outbox `1.10.1` | 认证服务在业务事务内通过 Outbox 投递 RabbitMQ，发布失败必须重抛，禁止点对点 HTTP 兜底 |
| **工程质量门禁** | NullAway `0.14.4` · Checkstyle `14.5.0` · ArchUnit `1.5.1` · Spring Modulith · JaCoCo `0.8.16` | 编译期空安全、静态架构边界无豁免、`*.domain.model` ≥ 60% 分支覆盖率 |

---

## 双部署形态与仓库资产

平台同一套业务代码支持两种正式部署形态，无需改写领域代码：

| 形态 | 入口服务 | 外部依赖 | 适用场景 |
|---|---|---|---|
| **单体模式（Lite / HA）** | [eagle-monolith-service](eagle-services/eagle-monolith-service/README.md)（`:8080`） | PostgreSQL + Redis（HA 共享 MinIO） | 中小规模快速落地，省去网关/Consul/MQ 运维；底座自动接管进程内调用、进程内事件、多模块 Flyway 与 i18n |
| **微服务模式** | [eagle-gateway-service](eagle-services/eagle-gateway-service/README.md)（`:8080`）+ [eagle-auth-service](eagle-services/eagle-auth-service/README.md)（`:9090`）+ [eagle-system-service](eagle-services/eagle-system-service/README.md)（`:8082`） | PostgreSQL + Redis + Consul + RabbitMQ + MinIO | 独立扩缩容、多团队解耦、全链路灰度与高可用多机部署 |

### 仓库核心模块

- **`eagle-services/`**：4 个可执行服务（`eagle-auth-service`、`eagle-system-service` 9 模块 Spring Modulith、`eagle-gateway-service` WebMVC 网关、`eagle-monolith-service` 单体聚合壳）+ `eagle-smoke-test`（Testcontainers 端到端冒烟测试）。
- **`eagle-starter/`**：15 个现役可复用 Starter（`common`、`data-jpa`、`restclient`、`openapi`、`redis`、`resource-server`、`tracing`、`amqp`、`outbox`、`scheduler`、`resilience`、`encrypt`、`audit-log`、`idempotency`、`id-generator`），详查 [Eagle Starter 集中索引](docs/EagleStarter集中索引.md)。
- **`eagle-bom/` & `build-logic/`**：统一依赖版本对齐 BOM、Gradle 约定插件、`scaffoldService` / `scaffoldModule` 脚手架与 `exportProjectTemplate` 整仓换标导出器。
<!-- fullstack:start -->
- **`web/`**：前端 Monorepo（`apps/shell` 基座、`apps/ops-remote` MF 2.0 远程微应用、`modules/system` 业务微模块、`packages/{core,contracts,api-sdk,ui,ai,config,mocks}`），详查 [web/README.md](web/README.md) 与 [web/AGENTS.md](web/AGENTS.md)。
<!-- fullstack:end -->

---

## 新人上手路径（4 步走）

1. **看懂底座全景**：阅读 [01 · 平台全景与架构地图](docs/guide/01-platform-overview.md)（双部署形态、9 个 Modulith 模块、15 个 Starter 能力版图）。
2. **本地把服务跑起来**：按 [02 · 本地快速上手与排错](docs/guide/02-quick-start.md) 选择单体、三服务 Compose 或 IDE `bootRun` 启动并完成首请求验证。
3. **开发第一个业务模块/服务**：对照 [03 · 产品开发实战（从 0 到 1）](docs/guide/03-product-development.md) 与 [新建项目与模块指南](docs/新建项目与模块指南.md) 完成建项、建模、多租户、接口与测试闭环。
4. **掌握红线、门禁与上线**：查阅 [04 · 架构规范与四大门禁](docs/guide/04-architecture-and-conventions.md) 及 [05 · 测试、可观测性与部署导航](docs/guide/05-deployment-and-ops.md)。

---

## 快速启动

### 方式一：单体本地启动（最轻量，仅需本机 PostgreSQL + Redis）

```bash
./gradlew :eagle-services:eagle-monolith-service:bootRun --args='--spring.profiles.active=local'
# 访问 http://localhost:8080/swagger-ui.html
```

### 方式二：三服务 Docker Compose 一键启动（Gateway + Auth + System + 全部中间件）

```bash
cp eagle-services/.env.dev.example eagle-services/.env.dev   # 按需填写本地密码（切勿提交）
./gradlew stageBootJar
docker compose --env-file eagle-services/.env.dev -f eagle-services/docker-compose.yml up -d --wait
# 网关聚合入口：http://localhost:8080/swagger-ui.html
```
<!-- fullstack:start -->

### 方式三：全栈前后端联调（真实网关 + React 前端）

```bash
make install-web
make dev-web    # 仅前端（MSW Mock，http://localhost:3000）
make dev        # 隔离后端栈(:8080) + 真实网关前端(:3000)；停止后端栈执行 make stop
```
<!-- fullstack:end -->

---

## 高频研发命令速查

| 场景 | 命令 |
|---|---|
| 编译、Checkstyle 与离线测试 | `./gradlew checkstyleMain test` |
| 全仓构建与覆盖率门禁 | `./gradlew build jacocoTestCoverageVerification` |
| 离线导出 OpenAPI 与错误码快照 | `./gradlew updateOpenApiContracts` |
| 同步跨服务集成事件契约 | `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` |
| 脚手架：新增业务微服务 / 模块 | `./gradlew scaffoldService -Pname=order -Pport=8083 -PmgmtPort=18083 -Pfeatures=jpa,redis` / `./gradlew scaffoldModule -PmoduleName=orders -PmoduleLevel=L2` |
| 整仓换标导出独立后端项目 | `./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud --init-git` |
| 端到端容器冒烟测试（需 Docker） | `./gradlew :eagle-services:eagle-smoke-test:monolithSmokeTest :eagle-services:eagle-smoke-test:monolithHaSmokeTest :eagle-services:eagle-smoke-test:smokeTest` |
<!-- fullstack:start -->
| 全栈契约同步 / 漂移核对 / 全检 | `make api` / `make api-check` / `make check`（浏览器 E2E：`make test-e2e`、`make test-live`） |
<!-- fullstack:end -->

---

## 全仓文档导航

完整分级目录见 **[docs/README.md（文档中心总索引）](docs/README.md)**。

| 分类 | 核心文档 |
|---|---|
| **开发者主线手册** | [文档中心总索引](docs/README.md) · [01 平台全景](docs/guide/01-platform-overview.md) · [02 本地上手](docs/guide/02-quick-start.md) · [03 产品开发实战](docs/guide/03-product-development.md) · [04 架构与门禁](docs/guide/04-architecture-and-conventions.md) · [05 测试与部署](docs/guide/05-deployment-and-ops.md) |
| **脚手架、Starter 与发布** | [新建项目与模块指南](docs/新建项目与模块指南.md) · [Eagle Starter 集中索引](docs/EagleStarter集中索引.md) · [Gradle 发布与使用指南](docs/Gradle发布与使用指南.md) · [RabbitMQ 死信队列策略](docs/rabbitmq-dlq-policy.md) |
| **服务与模块文档** | [服务模块地图](eagle-services/docs/service-modules.md) · [Auth](eagle-services/eagle-auth-service/README.md) · [System](eagle-services/eagle-system-service/README.md) · [Gateway](eagle-services/eagle-gateway-service/README.md) · [Monolith](eagle-services/eagle-monolith-service/README.md) · [文件存储](eagle-services/docs/oss-minio.md) · [WebSocket](eagle-services/docs/websocket.md) |
| **运维、部署与压测** | [多机 Compose 部署](eagle-services/docs/production-compose.md) · [Consul KV 配置](eagle-services/docs/consul-config.md) · [Helm 部署](deploy/helm/README.md) · [发布签收](deploy/release/README.md) · [生产运维手册](deploy/operations/README.md) · [k6 压测基线](perf/k6/README.md) |
| **契约、ADR 与 AI 规范** | [内部接口契约](docs/contracts/internal/README.md) · [架构决策 ADR](docs/adr/README.md) · [架构评审与演进归档](docs/architecture/README.md) · [AI 协作规则入口 (AGENTS.md)](AGENTS.md) |
<!-- fullstack:start -->
| **全栈与前端文档** | [全栈开发指南](docs/fullstack.md) · [前端总览](web/README.md) · [前端视觉契约 (DESIGN.md)](web/DESIGN.md) · [AI 低 Token API 索引](web/contracts/API_INDEX.md) · [前后端契约与 AI 最佳实践](web/docs/api-contracts-and-ai.md) |
<!-- fullstack:end -->

## License

[Apache License 2.0](LICENSE)
