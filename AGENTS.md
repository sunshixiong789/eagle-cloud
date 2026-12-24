# Eagle Cloud 项目规则

本文件是 Codex、Claude Code、Antigravity 等 AI 编程工具共用的项目规则入口。默认使用**简体中文**沟通（代码、命令、路径与技术专有名词保留英文）。只按当前任务读取相关规则和 Skill reference，**不要一次性加载全部内容**。

<!-- fullstack:start -->
## 全栈任务入口

- 一个任务围绕一个可验收的业务行为。先定位受影响的服务、接口和页面；仅涉及一端时只修改该端。不要为了目录对称而新增服务或跨层依赖。
- 本文件的工作方式与 Git 规则全仓适用。下文 Java、Gradle、DDD 与后端门禁仅约束后端。**凡读取、修改或排查 `web/` 下任意代码，必须先读取 `web/AGENTS.md`**（及受影响的 `web/apps/shell/AGENTS.md` / `web/modules/system/AGENTS.md`），再按需读取 `web/DESIGN.md` 与 `web/.agents/rules/`（`00-core`、`01-architecture-mf`、`02-api-contract`、`03-ui-tailwind-antd`、`04-security-tenant`、`05-ai-native`、`06-feature-dod-checklist`）；两边的 `.agents/` 路径均相对于各自工程根目录。
- 跨端功能按 `.agents/skills/eagle-fullstack-feature/SKILL.md` 实施；接口和错误码变更按 `.agents/skills/eagle-contract-sync/SKILL.md` 同步。后端模块用 `.agents/skills/eagle-cloud/`，前端模块用 `.agents/skills/eagle-web-module/`（代理指向 `web/.agents/skills/eagle-web-module/`）。
- 后端 DTO / Controller / ErrorCode 是定义来源，`docs/contracts/openapi/` 是权威快照。先查 `web/contracts/API_INDEX.md`，用 `make api` 更新所有派生产物，禁止手改生成文件。保持前后端可独立构建、发布、导出模板。
- 跨端交付执行 `make check`，主流程修改补 `make test-e2e` 和真实网关 `make test-live`。分开说明模拟数据、真实接口、登录链路和跳过项。禁止用 Mock 成功代替真实联调。命令和环境见 `docs/fullstack.md`。
<!-- fullstack:end -->

## 项目基线与仓库地图

- **架构**：DDD、六边形架构、Spring Modulith 模块化单体，保留未来微服务拆分能力。
- **技术栈**：Java 25（未开启 `--enable-preview`）、Gradle 9.9.x（Groovy DSL，`./gradlew`）、Spring Boot 4.2.0、Spring Cloud 2026.0.0、Spring Modulith 2.2.0、Hibernate 7.4.x、Jackson 3（核心类 `tools.jackson.*`，注解仍 `com.fasterxml.jackson.annotation.*`）。
- **基础设施栈**：纯 Servlet + Java 25 虚拟线程运行模型（禁用 WebFlux / Reactor），注册配置中心为 Consul，消息队列为 RabbitMQ，日志脱敏使用 `LogMask`。
- **`eagle-services/`**：
  - `eagle-auth-service`（认证授权核心服务）
  - `eagle-system-service`（9 模块 Spring Modulith 单体服务）
  - `eagle-gateway-service`（Spring Cloud Gateway Server WebMVC，纯 Servlet + 虚拟线程）
  - `eagle-monolith-service`（Auth 与 System 的单进程装配入口，支持 Lite 与 HA）
  - `eagle-smoke-test`（显式端到端冒烟测试，不进入默认 `test` / `check`）
- **`eagle-starter/`**：15 个现役 Starter（以 `settings.gradle` 为准：`common`、`data-jpa`、`restclient`、`openapi`、`redis`、`resource-server`、`tracing`、`amqp`、`outbox`、`scheduler`、`resilience`、`encrypt`、`audit-log`、`idempotency`、`id-generator`）。
- **`eagle-bom/` & `build-logic/`**：`eagle-bom` 负责依赖版本对齐（子模块不写第三方版本号）；`build-logic` 提供构建约定插件、`scaffoldService` 脚手架与 `exportProjectTemplate` 整仓模板导出器。
- **模块级约束**：`eagle-gateway-service`、`eagle-system-service`、`eagle-auth-service` 与 `eagle-starter/` 下配有轻量子目录 `AGENTS.md`，在该目录工作时会自动生效。

## 工作方式与反幻觉红线

- **先求证再编码**：本仓为 Boot 4 / Jackson 3 / Hibernate 7 / Java 25 且含大量 Eagle 自有 API，修改前必须先阅读相邻实现、构建配置、测试和相关规则，**不要凭 Boot 3 / Jackson 2 记忆编造 API**。
- 优先使用内置代码检索工具或 `rg` / `rg --files` 定位代码；遵循目标模块已有结构、命名和实现模式。
- 只修改任务相关文件，不覆盖用户已有改动，不做无关重构或全局格式化。
- 先定位根因再修复，禁止以吞异常、放宽校验、删除测试或硬编码配置掩盖问题。

## 后端硬约束

- 分层依赖保持 `interfaces -> application -> domain <- infrastructure`。
- 同服务跨模块协作合法路径：**同步读**走「上游 OHS（`@NamedInterface("query")`）+ 下游 ACL（`infrastructure/adapter/`）」，**异步通知**走领域事件（`@NamedInterface("event")`）；仅核心域强一致同事务协同允许受控例外——显式通过 `@NamedInterface("command")` 或反转 `@NamedInterface("port")` 暴露写协同（如 `userrole -> tenant::command` 与 `tenant::port`），严禁将写操作混入 `query` 契约，禁止穿透其他模块内部包，禁止核心域与 `base` 反向依赖边缘模块，禁止直接透传上游 DTO 给下游 Controller，也禁止业务域旁路自建第二套推送/广播通道。
- 跨服务协作：异步写走聚合根 `registerEvent()` + Outbox → RabbitMQ（禁止 `@OutboxHandler` 对特定消费方加点对点 HTTP 兜底）；同步读走 `/internal/**` + 各业务域自有 `infrastructure/remote/` ACL，禁止在 `@Transactional` 内发起远程调用。
- 聚合根继承 `BaseAggregateRoot<T>`（无 public setter），子实体继承 `BaseEntity`（审计字段为 `createBy/updateBy/createTime/updateTime`，无默认软删除字段），领域事件基于 `BaseEvent`；聚合间只存 ID，**禁止物理外键**。
- 对外 API 直接返回数据（无 `ApiResult` 包装），不暴露持久化实体；`interfaces.dto` 顶层 DTO 一律使用 Java `record`。
- 错误码枚举实现 `ErrorCode`，通过工厂方法创建对应 `AppException`（资源不存在用 `toNotFoundException()`）；变更接口、事件、Schema 或配置键时须处理兼容性与仓库内调用方。
- 配置统一走 `@ConfigurationProperties`（禁止 `@Value("${...")`），通过 `application*.yml` 与环境变量管理；禁止提交密钥、令牌、真实凭据、`.env` 或本地 `gradle.properties`。
- Starter 使用 `@AutoConfiguration` + 类型安全 Properties，注册到 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`，不设 `eagle.xxx.enabled` 总开关。
- 数据库、缓存、消息和远程调用须考虑幂等性、事务边界、超时、重试、失败处理和可观测性；认证、上传、缓存和消息功能不得绕过已有安全与数据边界。

## 工程门禁、测试与注释

- **编译与静态门禁**：
  - `compileJava`：启用 **NullAway**（JSpecify `@NullMarked` / `@Nullable`；`@NullMarked` 包内禁止冗余 `@NonNull`）。
  - `checkstyleMain`：强制校验 4 项规则——JPA 实体禁 `@Data`/`@Builder`；`interfaces.dto` 顶层必须为 `record`；**所有生产源码 Java `interface` 及其公开/包级方法必须编写中文 Javadoc**（说明契约职责、参数/返回值与异常/降级边界）。
  - `test`：ArchUnit（`LayeredArchitectureTest` / `ArchitectureBoundaryTest`）与 Spring Modulith（`ModulithArchitectureTest`）无冻结豁免；默认测试必须离线可运行，**不得依赖真实数据库、Redis、Consul、RabbitMQ、网络或文件系统**（使用 Mockito、Fake 或 fixture）。
  - `jacocoTestCoverageVerification`：各模块指令覆盖率基线 + `*.domain.model` 包 **≥ 60% 分支覆盖率**。
- **验证命令**（按改动范围选取；若当前沙箱缺少 JDK 25、Gradle 缓存或 Docker 导致无法运行，须在答复中明确说明原因）：
  ```bash
  ./gradlew :eagle-services:{svc}:test                                      # 受影响服务单测与架构测试（离线可跑）
  ./gradlew :eagle-services:{svc}:test --tests "*ModulithArchitectureTest"  # Modulith 边界 / @NamedInterface 变更
  ./gradlew checkstyleMain                                                  # 全仓 Checkstyle 门禁
  ./gradlew :eagle-services:eagle-auth-service:updateEventContracts         # 跨服务集成事件变更后同步契约样例
  ./gradlew updateOpenApiContracts                                          # 对外 Controller / DTO / ErrorCode 变更后离线同步 OpenAPI 与错误码契约快照
  ./gradlew build jacocoTestCoverageVerification                            # 公共契约 / Starter / BOM / Gradle 变更全检
  ./gradlew -p build-logic test && ./gradlew verifyServiceTemplate          # build-logic 或脚手架变更
  ./gradlew verifyProjectTemplate                                           # 整仓模板导出器变更（端到端导出并跑全仓验证）
  ./gradlew :eagle-services:eagle-smoke-test:monolithSmokeTest :eagle-services:eagle-smoke-test:monolithHaSmokeTest
  ./gradlew :eagle-services:eagle-smoke-test:smokeTest                      # 端到端冒烟测试（需 Docker / Testcontainers，显式触发）
  ```
- 修复缺陷时补充能复现问题的测试，测试名表达业务场景与预期结果（`should{行为}When{前提}` + 中文 `@DisplayName`）。
- 注释保持克制，只在复杂业务规则、架构约束、兼容性处理或非直观副作用处用简短中文说明原因和边界；不写复述代码的注释，及时删除过期注释与注释掉的代码。

## 按需读取 Rules

规则真源位于 `.agents/rules/`。只读取本次任务相关的 1–3 个规则，不要全量预加载；若文档与当前代码/测试不一致，以代码和测试为准并指出差异。

| 场景 | 规则路径 |
| --- | --- |
| 命名、Java 风格、Lombok、空安全、测试、依赖 | `.agents/rules/00-core.md` |
| Java 25：record、sealed、模式匹配、虚拟线程 | `.agents/rules/01-java25.md` |
| DDD 分层、Modulith、领域事件、集成事件 | `.agents/rules/02-architecture.md` |
| REST、OpenAPI、异常、错误码、i18n | `.agents/rules/03-api-error.md` |
| JPA、索引、事务、并发、Schema | `.agents/rules/04-data.md` |
| 安全、数据权限、审计与日志 | `.agents/rules/05-security.md` |
| Spring Boot 4、Jackson 3、Starter、HTTP 客户端 | `.agents/rules/06-boot4.md` |
| 高频陷阱与 PR 自检 | `.agents/rules/07-checklist.md` |
| 内聚、耦合、可维护性 | `.agents/rules/08-quality.md` |
| 网关边界、Gateway WebMVC、Filter 顺序 | `.agents/rules/09-gateway.md` |

本仓库服务特有的模块划分与私有能力按需查阅 `eagle-services/docs/`（`service-modules.md`、`oss-minio.md`、`websocket.md`、`consul-config.md`）；变更 Starter、脚手架或公共规范时同步维护 `.agents/skills/eagle-cloud/`。

## Git

- **验收后自动本地提交**：每完成一个功能模块或独立任务，且对应的编译、静态检查与测试验收全部通过后，**自动执行本地 `git commit`**（无需再等待确认）；但**不自动 `git push`**（仅在用户明确要求时推送）。
- **提交边界与安全**：提交前先检查 `git status -s`，**只暂存本次任务相关的文件**，严禁把用户原有的未提交无关改动、`.env`、`gradle.properties`、密钥或临时产物一并提交；若验收未通过、沙箱无法验证或用户要求暂不提交，则不提交并说明原因。
- Commit 使用带 scope 的 Conventional Commits（例如 `feat(auth): add account aggregate root`），提交后在答复中注明 commit hash 与变更摘要。
- 不执行破坏性 Git 命令，不覆盖或清理用户已有改动。
