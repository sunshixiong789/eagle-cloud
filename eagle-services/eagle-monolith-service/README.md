# eagle-monolith-service

Eagle 平台**单体聚合启动壳**：将 `eagle-auth-service`、`eagle-system-service`（及后续遵守约定的业务服务）聚合为单进程运行，去掉 Gateway、Consul、RabbitMQ 与 XXL-Job Admin，仅依赖单库 PostgreSQL（`public` schema）与 Redis，默认监听 `:8080`。

## 定位

- **单进程聚合**：依赖各业务服务的普通 `jar` 变体（不影响各服务独立打包 `bootJar` 部署），由 `EagleMonolithApplication` 统一拉起。
- **双模式零侵入切换**：通过 `eagle.deployment.mode=monolith` 与底座 Starter 自动装配接管 Flyway、i18n、入口过滤、前缀剥离、进程内调用与进程内事件分发。
- **适用场景**：中小规模或单机 / 简化集群部署，免去网关、配置中心与消息队列运维成本，同时保留后续拆回微服务的 DDD / Modulith 边界。

## 启动与 Profile

```bash
./gradlew :eagle-services:eagle-monolith-service:bootRun --args='--spring.profiles.active=local'
```

常用访问端点（默认端口 `8080`）：

| 端点 | 默认地址 | 说明 |
|---|---|---|
| Swagger UI | http://localhost:8080/swagger-ui.html | 按 `all` / `auth` / `system` 分组展示 |
| API Docs | http://localhost:8080/v3/api-docs | OpenAPI 3 聚合文档 |
| OAuth2 Token | http://localhost:8080/oauth2/token | 令牌颁发端点 |
| 登录页 | http://localhost:8080/login | 统一登录入口 |
| WebSocket | http://localhost:8080/ws-stomp | STOMP 长连接端点（已放行鉴权） |

Profile 说明：

- **`application.yml`（基线）**：生产安全基线（`ddl-auto: validate`、`show-sql: false`、Actuator `show-details: never`、关闭 Consul、`eagle.deployment.mode=monolith`）。
- **`local`**：连接本机 PostgreSQL（`jdbc:postgresql://localhost:5432/eagle_monolith`）与 Redis（`127.0.0.1`），设置 `eagle.oauth.issuer=http://localhost:8080`，放开调试日志与 Actuator 详情。
- **`dev`**：放开 `com.eagle` / SQL 调试日志与 Actuator 运维端点（`health,info,metrics,loggers,env,beans,mappings,prometheus`）。
- **`prod`**：关闭 Swagger / API Docs，管理端口隔离至 `${MANAGEMENT_PORT:18080}`（仅暴露 `health,info,prometheus`），启用 ECS 结构化日志；同时强制外部注入 `CORS_ALLOWED_ORIGINS`（禁止 `*`）、`EAGLE_JWT_KEYSTORE_LOCATION`、`EAGLE_ADMIN_PASSWORD`、`EAGLE_REMEMBER_ME_KEY`，缺省或非法配置在启动期 fail-fast。

## 生产规格与存储

从[签收包](../../deploy/release/README.md#单体签收)生成部署值。设置 `EAGLE_DEPLOYMENT_SPEC` 后，启动时要求 prod 并对照容器传入的 `EAGLE_DEPLOYMENT_REPLICAS`、`EAGLE_DEPLOYMENT_POOL`、`EAGLE_DEPLOYMENT_ALLOCATED`、`EAGLE_DEPLOYMENT_SURGE` 与实际 Hikari 池。Lite 单副本挂载可写持久卷到 `/data/eagle/storage`。HA 至少两副本，全部使用同一 MinIO 地址和桶，弹性部署的副本声明取上限。未纳入签收的旧配置仅保留兼容启动能力。存量文件迁移、卷和 Secret 见[部署步骤](../../deploy/helm/README.md#单体部署)。

## Flyway 多服务单库迁移

在单库 `public` schema 下支持**每个被聚合服务独立执行 Flyway 迁移**，由 `eagle-data-jpa-starter` 的 `MonolithFlywayAutoConfiguration`、`IdempotentSharedTableResourceProvider` 与 `eagle-common-starter` 的 `MonolithDefaultsEnvironmentPostProcessor` 协同完成：

1. **自动发现与排序**：`eagle.deployment.mode=monolith` 时，扫描类路径下所有 `classpath*:db/migration/*/*.sql`（显式忽略 `monolith` 目录），按 `auth` 优先、其余模块字典序依次迁移。
2. **独立历史表**：每个服务使用独立的 `flyway_schema_history_<module>`（如 `flyway_schema_history_auth`、`flyway_schema_history_system`），彻底隔离各服务的 `V1__` 等版本号；第 2 个及之后迁移的模块自动开启 `baselineOnMigrate(true)` 与 `baselineVersion("0")`。
3. **共享表幂等改写**：读取后续模块 SQL 时，`IdempotentSharedTableResourceProvider` 在内存中自动将多服务可能重复声明的 5 张基础设施共享表（`eagle_audit_log`、`event_publication`、`outbox_record`、`outbox_instance`、`outbox_partition`）及其索引规范化为 `IF NOT EXISTS`，不修改源 SQL 文件也不影响独立微服务部署。
4. **默认配置兜底**：`MonolithDefaultsEnvironmentPostProcessor` 注入低优先级 `spring.flyway.locations=classpath:db/migration/monolith` 与 `spring.flyway.fail-on-missing-locations=false`，避免 Spring Boot 默认 Flyway 校验因无根目录脚本而失败。

**约束与注意点**：

- 各服务的迁移脚本**必须**放在二级模块目录 `db/migration/{module}/*.sql` 下（直接置于 `db/migration/` 根目录不会被自动发现；`scaffoldService` 脚手架默认生成即符合该约定）。
- `db/migration/monolith/` 目录会被策略跳过，单体壳自身不建议存放业务迁移脚本。
- 仅上述 5 张白名单共享表会自动做 `IF NOT EXISTS` 改写；各服务的业务表名、索引名必须在单库 `public` schema 下保持全局唯一。

## 国际化（i18n）自动聚合

在单体模式下支持**自动合并所有服务的国际化资源**，由 `eagle-common-starter` 通过 `META-INF/spring.factories` 注册的 `MonolithDefaultsEnvironmentPostProcessor` 在启动早期完成：

1. **自动发现与合并**：当 `eagle.deployment.mode=monolith` 时，自动扫描类路径下所有 `classpath*:i18n/*-messages*.properties`，提取 `i18n/{prefix}-messages`，并与公共 `messages` 合并后以**最低优先级**写入 `spring.messages.basename`（当前自动汇总为 `messages,i18n/auth-messages,i18n/system-messages`）。
2. **支持显式覆盖**：若在 `application.yml` 中显式指定了 `spring.messages.basename`，将覆盖自动发现的默认值。

**约束与注意点**：

- 各服务国际化文件须直接置于 `i18n/` 下并遵循 `{serviceKey}-messages_{zh_CN,en}.properties` 命名约定（不支持更深层子目录或自定义后缀；`scaffoldService` 脚手架默认即符合）。
- 所有服务的资源最终合并到同一个 `MessageSource`（按 `TreeSet` 字典序排列），不同服务的词条 key 须带服务或业务前缀（如 `error.auth.*`、`error.system.*`），避免同名 key 互相覆盖。

## 其他底座自动接管能力

除 Flyway 与 i18n 外，单体模式下底座自动接管以下能力，无需修改业务服务代码：

| 能力 | 单体实现机制 | 关键类 / 配置 |
|---|---|---|
| **普通 JAR 资源隔离** | `jar` 任务自动排除各服务独立 `application.yml`、`application-*.yml`、`banner.txt`、`static/favicon.ico`（`bootJar` 不受影响） | `eagle.service-conventions.gradle` |
| **嵌套启动类排除** | `@ComponentScan` 过滤掉被聚合子服务的 `@SpringBootApplication` 主类，由 `EagleMonolithApplication` 统一引导 | `ExcludeNestedSpringBootApplicationsFilter` |
| **去网关 Web 入口** | 自动注册全局 CORS（含 `prod`/`staging` 防 `*` fail-fast）、阻断 `/internal/**` 与带前缀 `actuator`，并按配置剥离 `/auth`、`/system` 前缀 | `MonolithWebAutoConfiguration`、`MonolithInternalPathBlockingFilter`、`MonolithPrefixStripFilter` |
| **安全链统一接管** | 停用 `AuthInternalSecurityConfig` 与 `SystemSecurityConfig`，由 `AuthWebSecurityConfig` 统一接管安全链并放行 `eagle.resource-server.permit-paths` | `AuthWebSecurityConfig` |
| **进程内跨服务同步调用** | `eagle.http-client.in-process-all: true` 使 `@HttpExchange` 直调本进程 `DispatcherServlet`，并自动跳过 OAuth2 `client_credentials` 取票 | `InProcessClientHttpRequestFactory`、`EagleOAuth2RestClientAutoConfiguration` |
| **进程内跨服务异步事件** | `eagle.amqp.transport: in-memory` 启用进程内 JSON Topic 路由分发；启动类排除 `RabbitAutoConfiguration` 与 `RabbitHealthContributorAutoConfiguration` | `InMemoryDomainEventPublisher`、`EagleAmqpAutoConfiguration` |
| **本地定时任务** | `MonolithDefaultsEnvironmentPostProcessor` 自动注入低优先级 `eagle.xxl-job.mode=local`，由本地调度器接管 `@XxlJob`（可被显式配置覆盖） | `LocalXxlJobScheduler`、`XxlJobAutoConfiguration` |
| **运行态探测与 Outbox / Consul** | 关闭 Consul Config / Discovery，使用进程内探针替代 Consul 探测；保留 Namastack Outbox 与单库表结构 | `LocalRuntimeProbeAdapter` |

## 新增业务微服务接入单体壳清单

当新增业务微服务（如通过 `./gradlew scaffoldService` 生成）需要并入 `eagle-monolith-service` 时，Flyway、i18n 与本地定时任务会自动发现；仍需手动补齐以下 **4 处**：

1. **添加项目依赖**：在 [`build.gradle`](build.gradle) 中引入新服务依赖，例如：
   ```groovy
   implementation project(':eagle-services:eagle-{name}-service')
   ```
2. **注册包扫描**：在 [`EagleMonolithApplication.java`](src/main/java/com/eagle/monolith/EagleMonolithApplication.java) 的 `@ComponentScan`、`@AutoConfigurationPackage` 与 `@ConfigurationPropertiesScan` 中追加新服务的根包。
3. **补充 OpenAPI 分组**：在 [`MonolithOpenApiConfig.java`](src/main/java/com/eagle/monolith/config/MonolithOpenApiConfig.java) 中新增该服务的 `GroupedOpenApi` Bean，并将其包名加入 `allOpenApiGroup`。
4. **合并配置与入口前缀**：由于子服务普通 `jar` 已排除各自 `application*.yml`，需将新服务必需的业务配置、匿名放行路径（`eagle.resource-server.permit-paths`）及去网关兼容前缀（`eagle.monolith.routing.strip-prefixes`）合并至 [`application.yml`](src/main/resources/application.yml)（及按需合并至对应 Profile 文件）。
