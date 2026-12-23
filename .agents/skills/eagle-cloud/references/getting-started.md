# 基于 Eagle Cloud 底座新建与接入业务项目、服务与模块

本文档面向基于 Eagle Cloud 底座（`com.eagle.service` Gradle 插件 + `com.eagle:eagle-bom` + 15 个现役 Starter + 模板生成器）创建独立新项目、新建业务微服务或划分服务内业务模块的场景。

## 〇、整仓导出独立新项目（`exportProjectTemplate`）

如需以整套底座为模板开启品牌、包名、仓库名、插件 ID 与配置前缀完全独立的新仓库，在源仓库根目录执行：

```bash
# 最简导出（自动推导 group=com.nova、repoName=nova-cloud、displayName="Nova Cloud"、domain=nova.com）
./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud --init-git

# 支持多级包名覆写（完整参数还含 --repo-name、--display-name、--domain、--force）
./gradlew exportProjectTemplate --brand=novapay --group=io.acme.novapay --target=../nova-pay-cloud --init-git
```

导出后进入目标仓库运行 `./gradlew -p build-logic test && ./gradlew checkstyleMain test` 验收，并在生产部署前替换开发态 `jwt-keystore.p12`。源仓库可通过 `./gradlew verifyProjectTemplate` 验证导出回归。

## 〇·二、在现有服务内新增 Spring Modulith 业务模块

1. 在服务包根下创建 `<module>` 目录，严格遵循单向分层：`interfaces/{controller,dto/{request,response}}` -> `application/{command,dto,service}` -> `domain/{model,repository,service,event,port}` <- `infrastructure/{adapter,persistence,remote,messaging}`，每个生产子包声明 `@NullMarked` `package-info.java`（**严禁** `application` 依赖 `interfaces.dto`）。
2. 在模块根包 `package-info.java` 声明 `@ApplicationModule(displayName = "...", allowedDependencies = {})`；对外只读查询或领域事件子包加 `@NamedInterface`，下游通过 `domain/port` + `infrastructure/adapter` ACL 接入。
3. 补齐 Flyway 脚本（`db/migration/<serviceKey>/`）与双语 i18n（`i18n/<serviceKey>-messages_{zh_CN,en}.properties`），运行 `./gradlew checkstyleMain test jacocoTestCoverageVerification` 验证（详版步骤见仓库 `docs/新建项目与模块指南.md`）。

## 一、推荐方式：用脚手架一键生成独立服务

在 `eagle-cloud` 仓库根目录执行 `scaffoldService`（`standalone` 模式），自动生成四层 DDD 结构、Spring Modulith 声明、`@NullMarked`、`com.eagle.service` 插件、四套 Profile、Flyway 初始脚本、三大架构测试（`LayeredArchitectureTest` / `ModulithArchitectureTest` / `ProfileConfigurationTest`）、`AGENTS.md` 以及本 Skill：

```bash
# 首次本地调试前，在 eagle-cloud 仓库发布插件、BOM 与 Starter 到 mavenLocal
./gradlew publishPluginsToMavenLocal publishToMavenLocal

# 生成外部独立业务服务
./gradlew scaffoldService -Pmode=standalone \
  -PtargetDir=../your-repo/your-order-service \
  -Pgroup=com.yourorg \
  -PbasePackage=com.yourorg.order \
  -Pname=order \
  -Pport=8083 \
  -PmgmtPort=18083 \
  -PerrorCodeBase=50000 \
  -Pfeatures=jpa,redis,amqp,idempotency
```

生成服务默认包含 `redis`。其余可选 `features` 用逗号分隔，包括 `jpa`、`amqp`、`idempotency`（自动带 `redis`）、`id-generator`、`resilience`、`audit-log`、`encrypt`、`scheduler`、`outbox`（自动带 `jpa`）。

## 二、手工接入（Gradle 配置）

### 1. `settings.gradle`

```groovy
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        mavenLocal() // 仅本地开发；CI / 生产请配置企业 Nexus 私服
        // maven { url = 'https://nexus.your-domain.com/repository/maven-public/' }
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        mavenLocal()
        // maven { url = 'https://nexus.your-domain.com/repository/maven-public/' }
    }
}

rootProject.name = 'your-order-service'
```

### 2. `build.gradle`

应用 `com.eagle.service` 插件即可一次性获得：**Java 25 工具链、`eagle-bom` 自动对齐、NullAway 编译检查、Checkstyle 门禁（内嵌规则，无需复制 `checkstyle.xml`）、JaCoCo 覆盖率配置、`bootJar` 分层与 Actuator/Mockito Agent 配置**。

```groovy
plugins {
    id 'com.eagle.service' version '2.0.0-SNAPSHOT'
}

group = 'com.yourorg'
version = '0.1.0-SNAPSHOT'

dependencies {
    // 必选核心底座（版本号统一由 com.eagle:eagle-bom 管理，禁止手写第三方版本号）
    implementation 'com.eagle:eagle-common-starter'
    implementation 'com.eagle:eagle-resource-server-starter'
    implementation 'com.eagle:eagle-openapi-starter'
    implementation 'com.eagle:eagle-tracing-starter'
    implementation 'com.eagle:eagle-restclient-starter'

    // 按场景叠加能力 Starter
    implementation 'com.eagle:eagle-data-jpa-starter'
    implementation 'com.eagle:eagle-redis-starter'
    // implementation 'com.eagle:eagle-amqp-starter'
    // implementation 'com.eagle:eagle-outbox-starter'
    // implementation 'com.eagle:eagle-idempotency-starter'
    // implementation 'com.eagle:eagle-id-generator-starter'
    // implementation 'com.eagle:eagle-resilience-starter'
    // implementation 'com.eagle:eagle-audit-log-starter'
    // implementation 'com.eagle:eagle-encrypt-starter'
    // implementation 'com.eagle:eagle-scheduler-starter'

    implementation 'org.springframework.boot:spring-boot-starter-webmvc'
    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui'
    implementation 'org.springframework.cloud:spring-cloud-starter-consul-discovery'
    implementation 'org.springframework.cloud:spring-cloud-starter-consul-config'

    // 使用 JPA 时启用 Flyway（PostgreSQL 驱动由 eagle-data-jpa-starter 传递提供）
    runtimeOnly 'org.springframework.boot:spring-boot-starter-flyway'
    runtimeOnly 'org.flywaydb:flyway-database-postgresql'

    // 本地加载 .env（禁止提交 .env 到 Git）
    runtimeOnly 'me.paulschwarz:spring-dotenv'

    // Spring Modulith 与共享 ArchUnit 分层测试基类
    compileOnly 'org.springframework.modulith:spring-modulith-core'
    testImplementation 'org.springframework.modulith:spring-modulith-starter-test'
    testImplementation testFixtures('com.eagle:eagle-common-starter')
}
```

> 若在 `eagle-cloud` 单仓内部开发服务，依赖坐标改写为 `project(':eagle-starter:eagle-xxx-starter')` 与 `id 'eagle.service-conventions'`；若外部独立仓未应用 `com.eagle.service` 插件，需显式引入 `implementation platform('com.eagle:eagle-bom:2.0.0-SNAPSHOT')`。

## 三、推荐 Starter 组合

| 业务场景 | 推荐 Starter |
|---|---|
| 标准 CRUD + 鉴权 + 文档 + 追踪 | `common` + `data-jpa` + `redis` + `resource-server` + `openapi` + `tracing` + `restclient` |
| 高并发交易（订单 / 支付 / 库存） | 在标准组合上叠加 `amqp` + `outbox` + `idempotency` + `id-generator` + `resilience` |
| 敏感字段落库 / 合规审计 | 叠加 `encrypt` + `audit-log` |
| 分布式批处理定时任务 | 叠加 `scheduler` |

## 四、对接平台基础设施（Auth / Gateway / Consul / Prometheus）

1. **JWT 鉴权（`eagle-auth-service`）**：配置 `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` 指向认证服务 `/.well-known/jwks.json`，公开端点通过 `eagle.resource-server.permit-paths` 声明；服务间 `/internal/**` 机器接口通过 `InternalServiceSecurity` 校验 scope（详见 `references/resource-server.md` 与 `references/restclient.md`）。
2. **网关路由（`eagle-gateway-service`）**：Gateway WebMVC 无自动发现路由，须在网关 `spring.cloud.gateway.server.webmvc.routes` 显式声明 `lb://<serviceId>`（具体路径置于兜底前缀之前；HTTP 路由可挂 `CircuitBreaker` 与仅限 `GET` 的 `Retry`）。
3. **Consul 配置中心**：外部配置优先级 `环境变量 > Consul KV（config/<spring.application.name>,<profile>/data）> application-<profile>.yml > application.yml`。
4. **管理端口隔离与可观测性**：生产环境将 Actuator 暴露在独立 `management.server.port`（如 `18083`），输出 ECS 结构化日志并调低追踪采样率（`eagle.tracing.sampling-probability: 0.1`），Prometheus 采集 `/actuator/prometheus`。
5. **跨服务事件**：消费方独立声明 `XxxMessage extends BaseEvent` 并按 `eventId` 幂等，**禁止**引入生产方事件包；发送方采用 `eagle-outbox-starter` + `eagle-amqp-starter`（详见 `references/outbox.md` 与 `references/amqp.md`）。

## 五、常用验证命令

```bash
./gradlew checkstyleMain test                   # 日常开发：Checkstyle + NullAway + 单测 + 架构测试
./gradlew test --tests "*ModulithArchitectureTest"
./gradlew build jacocoTestCoverageVerification  # 完整构建与覆盖率校验
```

`com.eagle.service` 默认对外部服务启用 `eagleCoverage` 门禁（默认整体指令覆盖率 ≥ `0.50`、`*.domain.model` 分支覆盖率 ≥ `0.60`），可在服务 `build.gradle` 中按需调整：

```groovy
eagleCoverage {
    minimumInstructionCoverage = 0.60
    minimumDomainBranchCoverage = 0.60
}
```

## 六、在多仓库间复用本 Skill

- **单仓自带（推荐）**：通过 `scaffoldService -Pmode=standalone` 生成的服务会自动包含本 Skill（`.agents/skills/eagle-cloud/`）及定制 `AGENTS.md`，团队成员 clone 即用。
- **本机全局共享**：可将本目录复制或软链接到 `~/.codex/skills/eagle-cloud`（Codex）与 `~/.gemini/config/skills/eagle-cloud`（Antigravity），即可在任意基于 Eagle Cloud 的业务仓库中自动激活。

## 外部项目聚合成单体启动

如果基于本底座新建了独立微服务仓库（或内部模块）并希望与 `eagle-auth-service`、`eagle-system-service` 合并为一个单体进程运行（单库单 `public` schema，不部署 Gateway / Consul / RabbitMQ）：

1. **业务服务约定**：使用 `./gradlew scaffoldService -Pmode=standalone ...` 生成的服务已自动将 Flyway 与国际化文件隔离在 `db/migration/{serviceKey}/` 和 `i18n/{serviceKey}-messages_*.properties`。确保各业务模块也发布普通 JAR（保留 `application*.yml` 仅在各自 `*-exec.jar` 生效）。
   - 若业务模块自定义了 `SecurityFilterChain`，必须标注 `@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)` 避免单体聚合冲突；公开路径统一配在 `eagle.resource-server.permit-paths`。
   - 若使用了 `@XxlJob` 定时任务，单体模式默认由底座切换 `eagle.xxl-job.mode=local`，可在单体配置中按需补充 `eagle.xxl-job.local-crons.<jobName>`。
2. **创建薄聚合启动壳**（参考仓库内 `eagle-services/eagle-monolith-service`）：
   - `build.gradle`：应用 `id 'com.eagle.service'`，依赖 `com.eagle:eagle-auth-service`、`com.eagle:eagle-system-service` 与自研业务模块（均由 `com.eagle:eagle-bom` 对齐版本）。
   - 启动类：使用 `ExcludeNestedSpringBootApplicationsFilter` 自动过滤各子模块 `@SpringBootApplication`，无需枚举主类名：
     ```java
     @SpringBootApplication(excludeName = {
             "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration",
             "org.springframework.boot.rabbitmq.autoconfigure.health.RabbitHealthContributorAutoConfiguration"
     })
     @ComponentScan(
             basePackages = {"com.example.monolith", "com.eagle.auth", "com.eagle.system", "com.example.order"},
             excludeFilters = @ComponentScan.Filter(
                     type = FilterType.CUSTOM,
                     classes = ExcludeNestedSpringBootApplicationsFilter.class))
     @AutoConfigurationPackage(basePackages = {"com.eagle.auth", "com.eagle.system", "com.example.order"})
     @ConfigurationPropertiesScan(basePackages = {"com.example.monolith", "com.eagle.auth", "com.eagle.system", "com.example.order"})
     @EnableCaching
     @EnableEagleAuditLogController
     public class AppMonolithApplication { ... }
     ```
   - `application.yml`：开启核心开关即可，无需手动罗列 `spring.flyway.locations` 或 `spring.messages.basename`：
     ```yaml
     eagle:
       deployment:
         mode: monolith
       amqp:
         transport: in-memory
       http-client:
         in-process-all: true
       authorization:
         system:
           enabled: true
       monolith:
         routing:
           strip-prefixes: [/auth, /system, /order]
     spring:
       cloud:
         consul:
           enabled: false
           config:
             enabled: false
           discovery:
             enabled: false
     ```

## 统一 SaaS 生成服务的生产撤权

最小模板也包含 Redis Starter。生产连接 Auth 使用的同一撤权库和键前缀，配置 `eagle.resource-server.token-blacklist.fail-open=false`。缺少令牌标识、Redis Bean 或可用校验结果时拒绝访问。就绪探针始终包含 Redis，启用 JPA（含 Outbox 隐式启用）时同时检查 db。存活组不依赖数据库。新服务接入前执行 `verifyServiceTemplate`，覆盖最小与完整特性两组。既有生成服务需要同步上述依赖、配置及行为测试。

## 生产注册与接入复核

独立进程使用 prod、可路由的 CONSUL_INSTANCE_IP、业务 SERVER_PORT 和管理 MANAGEMENT_PORT。注册 ID 由服务名、发现地址和业务端口组成。升级随机 ID 的旧模板时逐副本摘旧、重启、核对 readiness 和 passing 端点，检查业务、审计、Outbox 的 Flyway 列表缩进一致。单体通过 eagle-monolith-service 聚合，合并扫描、配置、OpenAPI 和路由前缀。底座验收同时覆盖 monolithSmokeTest、monolithHaSmokeTest 和 smokeTest，生成服务执行 verifyServiceTemplate 会打包完整和最小样例。用 python3 -B deploy/verification/service_discovery.py 验证注册数，加 --readiness 实测临时数据库断开与恢复。
