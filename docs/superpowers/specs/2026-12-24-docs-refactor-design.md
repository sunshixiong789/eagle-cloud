# Eagle Cloud 开发者文档体系重构设计

- **日期**：2026-12-24
- **方案**：方案 A — 重构面向开发者的核心 Markdown 文档体系，同时完整兼容现有校验路径与模板导出
- **目标读者**：刚接触 Eagle Cloud 底座、具备一定 Java / Spring Boot 基础、希望快速理解底座全貌并上手开发业务产品的研发人员

---

## 1. 意图与背景

当前仓库包含 80+ 篇 Markdown 文档，分散在根目录、`docs/`、`eagle-services/docs/`、`eagle-starter/*/USAGE.md`、`deploy/` 与 `.agents/` 中，存在三类影响新人上手的问题：

1. **入口失焦且与现状滞后**：根 `README.md`（659 行）同时堆砌了快速开始、运维部署、压测与 Helm 细节，却未体现当前的双部署形态（`eagle-monolith-service` 单体聚合 Lite/HA vs 微服务三服务），且 Modulith 模块表停留在旧版 8 模块（漏掉 `tenant` 多租户模块）。
2. **开发者路径与审计归档混杂**：`docs/architecture/` 存放了大量多轮架构复评与验收证据，新人进入仓库无法区分“必读开发文档”与“历史演进/运维归档”。
3. **缺少从 0 到 1 的端到端产品开发闭环**：各 Starter 的 `USAGE.md` 与 `.agents/rules/` 都很详实，但缺少一篇把“选型 → 建模块/建服务 → 写领域模型/多租户/错误码/Flyway/Controller → 跨模块与跨服务协作 → 过门禁测试”串成一条线的结构化实战指南。

### 目标

- 30 秒内通过根 `README.md` 看懂底座定位、架构、双部署形态、技术栈与学习路径。
- 通过 `docs/README.md` 与 `docs/guide/` 5 篇结构化核心手册，系统化展示底座**所有关键细节**（架构、模块、多租户、认证安全、15 个 Starter、工程门禁、测试与部署）。
- 提供可直接照搬的**端到端产品开发实战教程**，让有基础 Java 经验的开发者能在半天内写出完全符合 NullAway / Checkstyle / ArchUnit / Modulith / JaCoCo 门禁的业务代码。
- 修正现有服务级 README 中与代码脱节的过时信息（`eagle-system-service/README.md`、`eagle-gateway-service/README.md`）。

### 非目标

- 不引入静态文档站框架（如 VitePress / Docusaurus），保持纯 Markdown 与纯 Java 仓库纯净性。
- 不修改或删除 `docs/adr/`、`docs/architecture/` 历史决策与复评归档，仅在总索引中清晰归类。
- 不重命名受 `deploy/verification/rules.py` 与源码注释引用的既有文件（如 `docs/新建项目与模块指南.md`、`docs/EagleStarter集中索引.md`、`docs/rabbitmq-dlq-policy.md`、`eagle-services/docs/service-modules.md`）。
- 不重写 15 个 Starter 各自的 `USAGE.md` 全文（它们作为各 Starter 的深入参考手册，由总索引与 `docs/EagleStarter集中索引.md` 精确引流）。

---

## 2. 约束条件

1. **自动化规则校验**：`deploy/verification/rules.py` 必须通过（退出码 0）。涉及文件必须保留合法表述：
   - Outbox 失败边界：明确“禁/不设点对点 HTTP 兜底”，不得出现误导性 HTTP 补发描述；
   - 缓存层级：禁止在 `README.md`、`docs/新建项目与模块指南.md`、`docs/EagleStarter集中索引.md` 等文件中出现“多级缓存”或“Redis/Redisson + Caffeine”等错误描述；
   - `eagle-services/docs/service-modules.md` 中的 Modulith 表格须与 `package-info.java` 的 `allowedDependencies` 严格一致；
   - `eagle-services/eagle-auth-service/README.md` 中的手机号事件默认外发策略校验不得破坏。
2. **模板导出兼容性**：所有新增与修改文档将随 `exportProjectTemplate` 被换标导出，正文中的品牌、包名、仓库名、域名应遵循标准写法（`Eagle Cloud`、`eagle-cloud`、`com.eagle`、`eagle.com`、`eagle`），避免制造难以替换的变体拼写。
3. **单一事实源**：版本号严格对齐 `gradle/libs.versions.toml` 与 `eagle-bom/build.gradle`；模块、端口、Filter 顺序、表名、配置项严格对齐当前源码与 `.agents/rules/`。

---

## 3. 备选方案对比

| 方案 | 描述 | 权衡 | 结论 |
|---|---|---|---|
| **方案 A（已选）** | 重构根 `README.md`，新建 `docs/README.md` + `docs/guide/01~05` 结构化文档中心，升级 `docs/EagleStarter集中索引.md` 并修正过时子服务 README，保留原有受校验文件路径 | 改动聚焦、零破坏现有脚本与外部链接、同时给新人极清晰的结构化阅读动线 | **采用** |
| 方案 B | 统一改为全英文目录与文件名，迁移全部 `docs/` 与 `eagle-services/docs/` 并修改 `rules.py` 和源码注释 | 路径风格更统一，但影响面大，易与现有脚本、ADR、`.agents/` 规则引用冲突 | 放弃 |
| 方案 C | 在 Markdown 之外增加 VitePress 等静态文档站 | 网页浏览体验更好，但会引入 Node 工具链与额外构建维护成本 | 放弃 |

---

## 4. 新文档信息架构与文件地图

```text
eagle-cloud/
├── README.md                                  # [重构] 平台总门户（精炼、高密度全景 + 学习路径）
├── docs/
│   ├── README.md                              # [新建] 文档中心总导航（按阶段/角色索引全仓文档）
│   ├── guide/                                 # [新建] 面向开发者的结构化核心手册（循序渐进）
│   │   ├── 01-platform-overview.md            #   1. 底座全景：定位、技术栈、双部署形态、服务与 9 模块地图、内置能力
│   │   ├── 02-quick-start.md                  #   2. 本地上手：环境准备、单体/全栈/混合三条启动路线、首请求验证、排错表
│   │   ├── 03-product-development.md          #   3. 产品开发实战：4 种落地方式决策 + 从 0 到 1 完整业务模块代码闭环
│   │   ├── 04-architecture-and-conventions.md #   4. 架构与门禁：DDD/Modulith 协作矩阵、多租户、认证安全、数据缓存消息铁律、Boot 4 避坑、四大门禁速查
│   │   └── 05-deployment-and-ops.md           #   5. 测试、可观测性与部署导航：验证命令、Compose/Helm、监控追踪、压测与运维入口
│   ├── EagleStarter集中索引.md                 # [增强] 15 个 Starter 结构化能力矩阵、依赖图、场景套餐与配置速查
│   ├── 新建项目与模块指南.md                    # [审校] 保持完整工具参数说明，补齐与新文档中心的双向导航
│   ├── Gradle发布与使用指南.md                  # [保留] BOM / 插件 / Starter 发布指南
│   ├── rabbitmq-dlq-policy.md                 # [保留] RabbitMQ 死信队列保留策略
│   ├── contracts/                             # [保留] 集成事件、内部 HTTP 与 OpenAPI 契约
│   ├── adr/                                   # [保留] 13 篇架构决策记录（62 项决策）
│   └── architecture/                          # [保留] 架构评审、演进路线、技术债与验收归档
└── eagle-services/
    ├── eagle-system-service/README.md         # [修正] 将旧版 8 模块表同步为现役 9 模块表（含 tenant 及真实依赖）
    └── eagle-gateway-service/README.md        # [修正] 补齐 GatewayTenantHeaderFilter 与多租户限流分桶说明
```

---

## 5. 各文档详细内容规划

### 5.1 根 `README.md`（重构，约 220–260 行）

- **顶部定位与核心亮点**：一句话定位 + 当前版本（`2.0.0-SNAPSHOT`）+ 关键技术指标（Java 25 / Spring Boot 4.2.0 / Spring Cloud 2026.0.0 / Spring Modulith 2.2.0 / 虚拟线程）。
- **底座全景速览**：
  - 两种正式部署形态对比表（单体 `eagle-monolith-service` Lite/HA vs 微服务 `gateway + auth + system`）；
  - 仓库核心资产表（4 个可执行服务 + 15 个 Starter + `eagle-bom` + `build-logic` 脚手架/导出器）；
  - 内置开箱即用业务与技术能力分组清单。
- **新人上手路径（4 步走）**：直接链接到 `docs/guide/01` → `02` → `03` → `04` → `05`。
- **最简快速启动命令**：给出“单体最简启动”和“三服务 Docker Compose 一键启动”两条高频命令与默认端口表。
- **常用开发命令速查**：构建、测试、架构测试、脚手架、模板导出、契约同步。
- **全仓文档导航总表**：按“快速上手 / 核心能力 / 服务文档 / 运维部署 / 架构决策与归档”分组，并保留 Outbox 与缓存合规说明以通过 `rules.py`。

### 5.2 `docs/README.md`（新建）

- 作为 `docs/` 目录门户，按“读者的目标”组织阅读地图：
  - 我刚接触这个仓库（推荐顺序读 `01` → `02` → `04`）；
  - 我要基于底座开发新产品/新功能（`03` + `新建项目与模块指南` + `EagleStarter集中索引`）；
  - 我要看具体服务或 Starter 的 API 与配置（4 个服务 README + 15 个 `USAGE.md` 索引）；
  - 我要部署、压测、排障或看契约（`05` + `deploy/` + `perf/k6/` + `docs/contracts/`）；
  - 我想了解架构演进与决策依据（`docs/adr/` + `docs/architecture/`）；
  - 我使用 AI 编程工具协作（`AGENTS.md` + `.agents/rules/` + `.agents/skills/eagle-cloud/`）。

### 5.3 `docs/guide/01-platform-overview.md`（新建）

结构化呈现底座全部细节：
1. **平台定位与核心设计理念**（DDD + 六边形 + Spring Modulith + 纯 Servlet 虚拟线程 + 单体/微服务双模式）。
2. **技术栈与精确版本清单**（源自 `gradle/libs.versions.toml` 与 `eagle-bom/build.gradle`）。
3. **双部署形态详解**（Mermaid 拓扑图 + 单体 Lite / 单体 HA / 微服务三规格对比表 + 单体自动接管的 8 项底座机制汇总）。
4. **仓库模块全景**：
   - `eagle-bom`、`build-logic`（4 个内部约定插件 + 3 个可发布外部插件 + `scaffoldService` + `exportProjectTemplate`）；
   - 4 个可执行服务与 `eagle-smoke-test` 的端口、注册名、职责与数据库；
   - `eagle-system-service` 9 个 Spring Modulith 模块完整图谱（Mermaid 依赖图 + 职责/端口/`allowedDependencies` 表）；
   - `eagle-auth-service` 模块与 6 种 OAuth2 登录方式；
   - `eagle-gateway-service` 请求流转 Filter 链与显式路由表。
5. **15 个可复用 Starter 能力地图**（按基础/数据、消息/任务、高并发、安全/平台 4 类概览，详查指向 `EagleStarter集中索引.md`）。
6. **开箱即用核心平台能力**（多租户隔离、RBAC、站内信/公告、WebSocket/SSE、文件存储、审计日志、灰度染色、契约守护）。

### 5.4 `docs/guide/02-quick-start.md`（新建）

1. **前置环境准备**：JDK 25、Docker & Compose v2、IDE 设置（注解处理/Lombok、JDK 25、Gradle Wrapper）。
2. **三种本地启动方式（按推荐度）**：
   - 方式 A：单体模式本地运行（最轻量，仅需 PostgreSQL + Redis）；
   - 方式 B：三服务 Docker Compose 全栈一键启动（完整体验 Gateway + Auth + System + Consul + RabbitMQ）；
   - 方式 C：Docker 起中间件 + 本机 IDE/`bootRun` 联调（含 `local` Profile、`LOCAL_*` 覆盖与 Consul KV 说明）。
3. **验证环境是否跑通**：
   - 关键访问入口汇总表（单体 vs 网关）；
   - 使用默认客户端（`eagleWeb` / `eagleApp`）与初始化管理员完成登录/拿 Token/访问受保护接口的验证流程；
   - 离线验证测试命令（`./gradlew checkstyleMain test`）。
4. **Profile 体系与配置注入规则**：`application.yml`（生产安全基线） / `local` / `dev` / `prod` 差异表、`.env.*.example` 使用边界、PostgreSQL 空库与 Flyway 初始化说明。
5. **新手启动高频问题排错表**（JDK 版本不匹配、`EAGLE_ADMIN_PASSWORD` 缺失、端口占用、Consul Token 跳过、Docker 网络等）。

### 5.5 `docs/guide/03-product-development.md`（新建）

1. **开工前决策：4 种产品开发落地方式怎么选**：
   - 决策表：整仓换标导出（`exportProjectTemplate`） vs 同仓新微服务（`scaffoldService --mode=in-repo`） vs 独立仓新微服务（`scaffoldService --mode=standalone`） vs 现有服务内新增 Modulith 模块。
2. **端到端实战：从 0 到 1 开发一个多租户业务模块（以「工单 `ticket`」为例）**：
   - 完整目录树展示（`interfaces / application / domain / infrastructure` + `package-info.java`）；
   - **Step 1**：声明 `@ApplicationModule` 与 `@NullMarked` 包注解；
   - **Step 2**：编写多租户聚合根（继承 `TenantBaseAggregateRoot<T>`、静态工厂、业务方法 + `registerEvent()`、枚举 `EnumType.STRING`、全局唯一索引、无物理外键）；
   - **Step 3**：定义错误码 `TicketErrorCode`（50000+ 号段）与双语 i18n（`i18n/ticket-messages_{zh_CN,en}.properties`）；
   - **Step 4**：编写 Flyway 迁移脚本（`db/migration/ticket/V1__init.sql`，含 `tenant_id` 前导索引与乐观锁 `version`）；
   - **Step 5**：编写 Repository 接口（带中文 Javadoc）与 Application Service（Command / View 隔离、`@Transactional` 边界、`@TransactionalEventListener(AFTER_COMMIT)`）；
   - **Step 6**：编写 REST Controller 与 `record` DTO（无 `ApiResult` 包装、Bean Validation、`@PreAuthorize` 正确用法、`@Idempotent` / `@AuditLog` / `@RateLimit` 示例）；
   - **Step 7**：跨模块与跨服务协作范式（同服务读 OHS+ACL、同服务异步事件、跨服务同步读 `RestClient` + `@HttpExchange`、跨服务异步写 Outbox → RabbitMQ）；
   - **Step 8**：注册与暴露（接入单体 `eagle-monolith-service` 4 步清单 / 接入 `eagle-gateway-service` 路由与 Prometheus 清单）；
   - **Step 9**：编写单元测试与运行 4 大工程门禁测试（领域分支覆盖率 ≥ 60%、`LayeredArchitectureTest`、`ModulithArchitectureTest`、`ProfileConfigurationTest`）。

### 5.6 `docs/guide/04-architecture-and-conventions.md`（新建）

把 `.agents/rules/00~09` 的精华转化为面向人类开发者的结构化参考手册：
1. **DDD 四层与 Spring Modulith 协作红线**（5 种协作场景唯一合法路径决策表）。
2. **多租户机制详解**（数据隔离基类、`TenantContext`、请求头校验、JWT 绑定、实时撤权、平台共享表例外）。
3. **安全与认证授权**（OAuth2 授权中心与资源服务器分工、`permit-paths` 与 `@PreAuthorize` 避坑、`SecurityUtils`、`InternalServiceSecurity`）。
4. **数据、缓存与消息核心约定**：
   - JPA 基类字段（`createBy/createTime`、无默认 `deleted`）、禁物理外键、索引全局唯一、防 N+1；
   - 缓存边界（Redisson 共享业务快照、Caffeine 仅限网关局部治理、TTL 约定与防穿透/击穿）；
   - 事务与消息（禁止事务内远程调用、Outbox 失败重抛且禁点对点 HTTP 兜底、消费端幂等、DLQ Broker Policy）。
5. **Java 25 / Spring Boot 4 / Jackson 3 必知差异**（常见从 Boot 3 / Jackson 2 迁过来的踩坑点）。
6. **四大自动化工程门禁与常见编译/测试报错速查表**（NullAway、Checkstyle 4 条规则、ArchUnit/Modulith、JaCoCo）。
7. **使用 AI 工具协作开发**（`AGENTS.md` + `.agents/rules/` + `.agents/skills/eagle-cloud/` 机制说明）。

### 5.7 `docs/guide/05-deployment-and-ops.md`（新建）

1. **研发验收与质量保障命令矩阵**（日常开发、PR 前必跑、契约同步、容器冒烟、模板防漂移）。
2. **契约治理**（OpenAPI 导出、集成事件契约、内部 HTTP API 契约）。
3. **部署方式导航**：
   - Docker Compose（开发环境全栈 / 生产双机 Compose）；
   - Kubernetes Helm Chart（通用 Chart、三服务 values、单体部署、灰度发布）；
   - Consul KV 配置与 ACL。
4. **可观测性、压测与生产运维导航**：
   - 端口隔离、ECS JSON 日志、Prometheus + Grafana + Tempo；
   - k6 压测基线脚本；
   - 故障演练、发布签收与运维手册入口。

### 5.8 既有核心文档同步升级

- **`docs/EagleStarter集中索引.md`**：保持路径与合规描述，增强为 15 个 Starter 完整信息表（模块名、定位、核心注解/入口类、关键配置前缀、依赖前提、`USAGE.md` 链接）+ 依赖拓扑 Mermaid 图 + 常见业务场景选型套餐。
- **`docs/新建项目与模块指南.md`**：核对与最新代码一致，补充顶部/底部指向 `docs/guide/03-product-development.md` 的互链。
- **`eagle-services/eagle-system-service/README.md`**：将严重过时的 8 模块表同步更新为当前 9 模块表（含 `tenant` 及准确的 `allowedDependencies`），保持所有 `rules.py` 校验词条有效。
- **`eagle-services/eagle-gateway-service/README.md`**：补全 `GatewayTenantHeaderFilter`（`HIGHEST_PRECEDENCE + 7`）与多租户限流分桶描述，对齐 `.agents/rules/09-gateway.md`。

---

## 6. 验证计划

1. 运行 `python3 -B deploy/verification/rules.py`，确认全部规则与文档一致性检查退出 0。
2. 运行脚本全量检查所有新增及修改 Markdown 文件中的相对链接与文件存在性，确保 0 断链。
3. 检查是否符合 `exportProjectTemplate` 换标命名规范（条件允许时执行 `./gradlew -p build-logic test` 验证模板导出器测试）。
4. 对照 `git diff --stat` 与 `git status -s` 确认只修改了文档相关文件，无任何非预期改动。
