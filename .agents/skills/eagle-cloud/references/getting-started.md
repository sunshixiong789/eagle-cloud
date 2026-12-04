# 基于 Eagle Cloud 底座新建与接入业务服务

本文档面向基于 Eagle Cloud 底座（`com.eagle.service` Gradle 插件 + `com.eagle:eagle-bom` + 15 个现役 Starter）构建独立业务微服务的场景。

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

可选 `features`（逗号分隔）：`jpa`、`redis`、`amqp`、`idempotency`（自动带 `redis`）、`id-generator`、`resilience`、`audit-log`、`encrypt`、`scheduler`、`outbox`（自动带 `jpa`）。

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
