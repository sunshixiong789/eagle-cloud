# Eagle Cloud 底座核心开发规范与避坑速查

本文件是面向所有基于 Eagle Cloud 底座开发的业务服务的**自包含核心约定**，汇总技术栈红线、DDD/Modulith 边界、工程门禁与高频踩坑项。

## 一、技术栈与反幻觉红线

- **技术基线**：Java 25（**未开启 `--enable-preview`**）、Spring Boot 4.2.x、Spring Cloud 2026.0.x、Spring Modulith 2.2.x、Hibernate 7.4.x、**Jackson 3**（核心类在 `tools.jackson.*`，注解仍在 `com.fasterxml.jackson.annotation.*`）。
- **先求证再编码**：不要凭 Spring Boot 3 / Jackson 2 记忆编造 API，也不要凭直觉猜 Eagle 自有工具类签名，先对照本 Skill `references/*.md` 与项目现有实现。
- **基础设施与运行栈约束**：
  - **运行模型**：全栈为纯 Servlet + Java 25 虚拟线程，禁止引入 WebFlux / Reactor。
  - **组件选型**：注册中心用 Consul，MQ 用 RabbitMQ（`eagle-amqp-starter`），方法级限流用 `eagle-resilience-starter` / `RedisRateLimiter`，跨服务一致性用本地事务 + Outbox（`eagle-outbox-starter`），日志脱敏仅用 `LogMask`。

## 二、DDD 分层、Java 25 与数据建模

- **四层依赖方向**：`interfaces -> application -> domain <- infrastructure`。
- **同服务跨模块通信**：同步读走「上游 OHS（`@NamedInterface("query")` / `"dead-letter"`）+ 下游 ACL（`infrastructure/adapter/`）」，禁核心域或共享基础模块反向依赖边缘域，禁将上游 DTO 直接透传给下游 Controller；异步通知走领域事件（`@NamedInterface("event")`），禁业务域旁路自建第二套推送/广播通道。
- 成员读取经 `userrole` 自有端口 `MembershipReads` 和 `TenantMembershipReadAdapter` 接入 `tenant::query`。角色初始化器 `RoleDataInitializer` 也使用该端口。成员写协同沿用 `tenant::command` 与反转的 `tenant::port`，保持原事务边界。
- **跨服务通信**：异步写走聚合根 `registerEvent()` + Outbox → RabbitMQ（`@OutboxHandler` 禁对特定消费方加点对点 HTTP 兜底）；同步读走 `/internal/**` + 各业务域自有 `infrastructure/remote/` ACL。
- **Java 25 默认写法**：
  - `interfaces.dto` 下顶层 DTO 与值对象一律用 Java `record`（不用 Lombok）；
  - 封闭类型层级用 `sealed interface ... permits` + `switch` 模式匹配（不写 `default`）；
  - 分批切片用 `Stream.gather(Gatherers.windowFixed(500))`，首尾元素用 `getFirst()` / `getLast()`。
- **实体与表设计**：
  - 聚合根继承 `BaseAggregateRoot<T>`（`com.eagle.datajpa.base.*`，`@Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)`，**无 public setter**，通过静态工厂创建与业务方法修改状态，领域事件用 `registerEvent()` 发出）；多租户隔离表分别继承对应的 `TenantBaseAggregateRoot<T>`、`TenantAuditableEntity`、`TenantBaseEntity`（由基类统一提供 `@TenantId` 与 `TenantEntityGuard` fail-closed `@PrePersist` 保护，**禁止**手写 `@TenantId` 或暴露 `public setTenantId`）；
  - 子实体继承 `BaseEntity`（允许 `@Getter @Setter @NoArgsConstructor`）；
  - **JPA 实体禁止 `@Data` 和 `@Builder`**；
  - 审计字段名是 `createBy / updateBy / createTime / updateTime`（`Long` + `LocalDateTime`，**不是** `createdBy / createdAt`），基类**不含 `deleted`** 字段；
  - **聚合间只存 ID，强制禁止物理外键**（所有 `@JoinColumn` / `@CollectionTable` 显式加 `foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)`）；
  - 枚举字段必须 `@Enumerated(EnumType.STRING)`；索引名含表名前缀且 schema 内全局唯一（`idx_{table}_{col}` / `uk_{table}_{col}`）；
  - 默认 `ddl-auto: validate`（禁 `update`），新增或修改 `@Entity` 必须同步新增 Flyway 迁移脚本（`src/main/resources/db/migration/`）。
- **事务、时间与金额**：
  - 写操作加 `@Transactional(rollbackFor = Exception.class)`，只读加 `@Transactional(readOnly = true)`，**禁止在 `@Transactional` 内调用远程服务**（本地 DB 与 `@ElementCollection` 读取收进独立短只读事务后再做远程聚合）；
  - 缓存失效放在 `@TransactionalEventListener(AFTER_COMMIT)` 执行，禁止事务提交前清缓存；纯 Redis/非 DB 监听器**禁止**加 `@Transactional`；
  - 过期/冻结/冷却等时间逻辑注入 `java.time.Clock`；金额统一 `BigDecimal`（禁 `new BigDecimal(double)`、除法指定 `RoundingMode`、判等用 `compareTo == 0`）。

### 成员及租户相关模块允许依赖

| 模块 | allowedDependencies |
|---|---|
| `userrole` | `base::dead-letter`、`log::query`、`tenant::query`、`tenant::command`、`tenant::port` |
| `file` | `userrole::query`、`tenant::query` |
| `message` | `tenant::query` |

## 三、REST API、异常、配置与安全

- **无 `ApiResult` 包装**：Controller 直接返回业务载荷（DTO `record` 或 `Page<T>`），创建返 `201`，语义由 HTTP 状态码表达；URL 用名词复数 kebab-case、禁止动词；内部机器接口放 `/internal/**`。
- **异常与错误码**：错误码枚举实现 `ErrorCode`（`com.eagle.common.exception.ErrorCode`），通过工厂方法创建对应 `AppException`——资源不存在用 `toNotFoundException()`（404）、越权用 `toForbiddenException()`（403）、冲突用 `toConflictException()`（409）、领域校验用 `toDomainException()`（400）、基础设施故障用 `toServiceException()`（500）；i18n 同步维护 `messages_zh_CN.properties` 与 `messages_en.properties`。
- **权限与当前用户**：
  - `eagle-resource-server-starter` 默认 `anyRequest().authenticated()`，**禁止**写冗余的 `@PreAuthorize("isAuthenticated()")` 或无效的 `@PreAuthorize("permitAll()")`，公开路径走 `eagle.resource-server.permit-paths`；
  - 获取当前用户只用 `SecurityUtils.getCurrentUser()` / `getCurrentUserId()` 或 `@AuthenticationPrincipal EagleUser`（**不用 `Jwt`**）；
  - 自定义 `SecurityFilterChain` 必须显式接入 `EagleJwtAuthenticationConverter`，否则 `hasRole(...)` 静默全 403。
- **配置绑定**：统一 `@ConfigurationProperties` + `@Validated`（**禁止 `@Value("${...")`**），敏感值用环境变量或 Jasypt `ENC(...)`，禁止提交密钥、令牌或 `.env`。

## 四、工程门禁与测试（由 `com.eagle.service` 内置）

- **NullAway（`compileJava`）**：每个生产包在 `package-info.java` 声明 JSpecify `@NullMarked`（子包需独立声明），可空显式标 `@Nullable`，`@NullMarked` 内禁止冗余 `@NonNull`。
- **Checkstyle（`checkstyleMain`）**：自动拦截 4 项——① JPA 实体禁 `@Data`/`@Builder`；② `interfaces.dto` 顶层必须为 `record`；③ **所有生产源码 Java `interface` 及其公开/包级方法必须编写中文 Javadoc**（说明契约职责、参数/返回值与异常/降级边界）。
- **ArchUnit & Spring Modulith（`test`）**：继承 `AbstractLayeredArchitectureTest`（来自 `testFixtures('com.eagle:eagle-common-starter')`）与 `ApplicationModules.verify()`，默认测试必须离线可运行（Mockito / Fake / fixture，不依赖真实 DB / Redis / MQ / Consul / 网络）。
- **JaCoCo（`jacocoTestCoverageVerification`）**：`*.domain.model` 包分支覆盖率 **≥ 60%**；单测命名 `should{行为}When{前提}` + 中文 `@DisplayName`，断言用 AssertJ `assertThat`。

## 五、高频踩坑速查表

| # | 易错点 | 正确写法 |
|---|---|---|
| 1 | 审计字段与软删除 | `createBy / updateBy / createTime / updateTime`；`BaseEntity` 无 `deleted` 字段 |
| 2 | 异步执行器 Bean 名 | `taskExecutor`（不是 `eagleTaskExecutor`）；开虚拟线程前必须设 `eagle.async.concurrency-limit` 为正数 |
| 3 | 分布式锁签名 | `DistributedLock.tryLock(key, long waitSec, long leaseSec, Supplier)` —— `long` 秒，不是 `Duration` |
| 4 | 缓存击穿防护 | `CacheProtectionUtil.getWithMutex(String key, Duration ttl, Supplier<T> loader, Class<T> type)` —— 4 个参数 |
| 5 | AMQP 消费者基类 | 继承 `AbstractAmqpListener<T>`，**手写构造器 `super(amqpProperties)`、禁 `@RequiredArgsConstructor`**，覆盖唯一 `getConsumerGroup()`，不用 `@RabbitListener` |
| 6 | AMQP 通配符与幂等 | 通配用 `#`（`ExchangeNaming.MATCH_ALL_ROUTING_KEY`）而非 `*`；幂等键用 `BaseEvent.eventId` 而非 MQ `MsgId` |
| 7 | Outbox 外发红线 | `eventId` 必须在业务事务构造事件时固化；`@OutboxHandler` 失败必须重抛异常，禁止吞异常 |
| 8 | Starter 装配规则 | 业务功能 Starter 不设 `eagle.xxx.enabled` 总开关，引入即生效（仅 `eagle.tenant.enabled` 作为跨底座多租户切换开关，默认 `false`）；Starter 内工具类须 `@Bean` 显式注册 |
| 9 | 日志脱敏与指标 | 日志用 `LogMask.phone/email/idCard/token`；业务指标用 `BusinessMetrics`，tag 禁高基数（如 `userId` / `orderId`） |
| 10 | 生产必改默认值 | `eagle.tracing.sampling-probability` 默认 `1.0`（生产应降为 `0.1` 等）；`open-in-view` 保持 `false` |

## 六、Git 与自动提交约定

- **验收后自动本地提交**：单个功能模块或独立任务完成开发，且 `checkstyleMain`、单测及架构校验全部通过后，自动仅暂存本次任务相关文件执行本地 `git commit`（使用带 scope 的 Conventional Commits），**不自动 `git push`**。
- 提交前先看 `git status -s`，严禁把用户原有未提交无关改动、`.env`、密钥或构建产物带入提交；验收未通过或用户要求先不提交时保留工作区改动并汇报。
## 模块生成与规则核验

在仓库根目录执行 `./gradlew scaffoldModule -PmoduleName=orders -PmoduleLevel=L2`，再运行 `./gradlew verifyModuleTemplate`。L1 到 L3 只生成封闭结构，避免预设业务权限。跨服务写按 ADR-0005 和本仓架构规则核对，缓存按 ADR-0008 核对。运行 `python3 -B deploy/verification/rules.py` 检查说明漂移。
