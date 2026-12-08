# 高频陷阱 + 架构门禁 + PR 自检

# 一、高频陷阱（写代码前先扫一眼）

容易出错的 Eagle 特有 API 与命名约定，全部已对照源码核实。

| # | 陷阱 | 正确写法 |
|---|---|---|
| 1 | 审计字段名 | `createBy` / `updateBy` / `createTime` / `updateTime`（**不是** `createdBy` / `createdAt`）；类型 `Long` + `LocalDateTime` |
| 2 | `BaseEntity` 无软删除字段 | 只有 `id/createBy/updateBy/createTime/updateTime/version`；需要 `deleted` 须显式声明 |
| 3 | 表名前缀 | `sys_` / `auth_` / `user_` / `eagle_`，**不是** `t_` |
| 4 | 异步执行器 Bean 名 | `taskExecutor`（**不是** `eagleTaskExecutor`） |
| 5 | 分布式锁签名 | `tryLock(String key, long waitTime, long leaseTime, Supplier<T>)` —— **`long` 秒，不是 `Duration`**；简写 `tryLock(key, supplier)` 默认 3s/30s |
| 6 | 缓存击穿防护 | `getWithMutex(String key, Duration ttl, Supplier<T> loader, Class<T> type)` —— **4 个参数** |
| 7 | 数据权限 | 通过 `Role` 上的枚举 `DataScope`（`ALL` / `SELF` / `DEPT` / `DEPT_AND_CHILD` / `CUSTOM`，**没有** `DEPT_ONLY` / `SELF_ONLY`）在应用服务或 Repository 显式过滤 |
| 8 | AMQP 消费者 | 继承 `AbstractAmqpListener<T>` 实现 `getTopic()` / `getEventClass()` / `handle(T)`，**不用** `@RabbitListener`（exchange 名运行时才定，注解常量表达不了）；**必须手写构造器显式 `super(amqpProperties)`，禁用 `@RequiredArgsConstructor`**（`AbstractDlqListener` 同理）。容器由 `AmqpListenerRegistrar` 启动期注册 |
| 9 | AMQP 通配 routing key | 用 `#`（零或多个单词，常量 `ExchangeNaming.MATCH_ALL_ROUTING_KEY`）；注意 AMQP 中 `*` 只匹配**恰好一个**单词，误用会导致静默收不到消息 |
| 10 | 业务数据库 | Auth 和 System 通过 `eagle-data-jpa-starter` 连接各自的 PostgreSQL 数据库 |
| 11 | 脱敏 | 日志脱敏用 `LogMask.phone/email/idCard/token`，响应体脱敏在 DTO/Mapper 显式处理 |
| 12 | 审计表名 | `eagle_audit_log`（**不是** `t_audit_log`） |
| 13 | Token 撤销 key | `token:blacklist:{jti}` + `account:online:{accountId}` |
| 14 | Jackson 包名 | 核心类 `tools.jackson.*`，注解仍 `com.fasterxml.jackson.annotation.*`（详见 `06-boot4.md`） |
| 15 | 幂等 key | 用 `BaseEvent.eventId`，**不用** MQ 的 `MsgId`（重投递会变） |
| 16 | 生产必改的默认值 | `eagle.storage.type` 默认 `local`；`eagle.tracing.sampling-probability` 默认 `1.0`（全采样） |
| 17 | 开虚拟线程前 | 必须先设 `eagle.async.concurrency-limit` 正数，否则无背压打爆下游 |
| 18 | 自定义 `SecurityFilterChain` | 一旦自定义 chain 取代 starter 默认 chain，`oauth2ResourceServer.jwt` **必须显式接 `EagleJwtAuthenticationConverter`**，否则 principal 不是 `EagleUser`，所有 `hasRole(...)` 静默失效（不报错、全部 403） |
| 19 | starter 里的 util 类 | 只标 `@Component` 业务服务扫不到（跨根包），必须在 `@AutoConfiguration` 里显式 `@Bean` 注册（见 `06-boot4.md`） |
| 20 | starter 装配开关 | **不存在** `eagle.xxx.enabled` 总开关，引入依赖即生效；条件注解只用于「选实现」而非「要不要装」 |
| 21 | dom4j 传递依赖 | `dom4j 2.1.3` 会传递 `pull-parser:2`（含 `org.gjt.xpp.*`），会导致启动期 SAX 解析器冲突，引入 dom4j 的服务必须 `exclude group: 'pull-parser'` |
| 22 | 注册中心 | 使用 `spring-cloud-starter-consul-discovery`，配置走 `spring.cloud.consul.*` |

---

# 二、ArchUnit 与静态门禁

## ArchUnit 分层门禁（`LayeredArchitectureTest`）

`eagle-auth-service` 与 `eagle-system-service` 共用 `eagle-common-starter` `testFixtures` 中的 `AbstractLayeredArchitectureTest`，新增规则一次改动双服务生效。**所有规则均零容忍执行——任何违例直接让测试失败。**

已纳入自动门禁的条目涵盖：分层依赖方向（`interfaces -> application -> domain <- infrastructure`，含 `application` 不得反向依赖 `interfaces` 或直接依赖 `infrastructure`）、domain 不依赖 Web 框架、禁止生产代码依赖 WebFlux / Reactor、聚合根无 public setter、`@Enumerated` 必须 `EnumType.STRING`、Mapper 不依赖 Repository、禁止 `BeanUtils`、应用服务命名、Controller 无 `try-catch`、禁止 `@Value("${...")` 注入配置、禁止冗余/无效 `@PreAuthorize("isAuthenticated()" / "permitAll()")`、禁止物理外键、实体 `@Index` 全局唯一、服务内 `ErrorCode` 唯一性、双语 i18n key 对齐。

## 包放置约定

| 约定 | 落地位置 | 理由 |
|---|---|---|
| `@ConfigurationProperties` 配置契约与四层平级 | `auth: core/config` | 配置是应用输入而非基础设施实现，同一个 `AdminProperties` application 和 interfaces 都要读；Controller 读配置不属于分层违例 |
| 集成事件契约（MQ 消息体）放消费侧 application 层 | `system: {module}/application/event`（如 `userrole/application/event`、`log/application/event`） | 它是消费端 application 用例方法的入参，infrastructure 的 MQ consumer 与显式内部补偿端点都是它的驱动适配器 |
| `ErrorCode` 枚举放 domain 层 | `system: */domain/model`、`auth: core/domain` | 领域规则的错误语义属于领域，避免领域聚合根反向依赖外层 |

Controller 需要限流器 / 黑名单等基础设施能力时，收进应用服务（见 `SmsApplicationService`、`AccountApplicationService.register`），不要直接注入。

**注意**：子实体（继承 `BaseEntity`）按 `00-core.md` **允许** `@Setter`，该规则只查聚合根。

复核命令：

```bash
grep -rc '@PreAuthorize("isAuthenticated()")' --include='*.java' eagle-services | grep -v ':0'
grep -rc '@PreAuthorize("permitAll()")'      --include='*.java' eagle-services | grep -v ':0'
grep -rE '@Value\("\$\{' --include='*.java' eagle-services eagle-starter | grep -v /build/

# 非 record 的 DTO 数量（预期 0）
find eagle-services -path '*interfaces/dto/*.java' -not -path '*/build/*' -not -name '*Test.java' \
  -exec grep -L '^public record ' {} + | wc -l
```

---

# 三、必跑命令

```bash
./gradlew :eagle-services:eagle-system-service:test                                  # 小改动
./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"  # Modulith 边界变更
./gradlew :eagle-services:eagle-auth-service:updateEventContracts                     # 变更跨服务集成事件后同步契约样例
./gradlew build jacocoTestCoverageVerification stageBootJar                           # 公共 starter / BOM / 跨模块契约 / CI 等效全检
```

模块路径以 `settings.gradle` 为准（`eagle-services:eagle-system-service` / `eagle-auth-service` / `eagle-gateway-service`）。

## 静态自检（跨模块全局复核；单服务规则已由 `LayeredArchitectureTest` 自动覆盖）

```bash
# 禁 @Value 注入配置
grep -rEn '@Value\s*\(\s*"\$\{' --include="*.java" eagle-services eagle-starter | grep -v /build/

# 漏网的物理外键（@ForeignKey 常换行，必须跨行检查）
find eagle-services eagle-starter -name "*.java" -not -path "*/build/*" -exec perl -0777 -ne \
  'while (/\@JoinColumn\b/g) { print "$ARGV\n" unless substr($_, pos(), 200) =~ /NO_CONSTRAINT/ }' {} \; | sort -u

# 重名索引（跨 schema 会导致 H2/PG 启动失败）
find . -name "*.java" -not -path "*/build/*" | xargs grep -hE "@Index\(name\s*=\s*\"" \
  | grep -oE 'name\s*=\s*"[^"]+"' | sort | uniq -c | awk '$1 > 1'

# 错误码撞号
find . -name "*ErrorCode.java" -not -path "*/build/*" -exec grep -hoE '\(([0-9]{4,6}),' {} \; \
  | tr -d '(,' | sort | uniq -d

# 规则提到的类是否真实存在（防止规则描述虚构 API）
for id in LogMask SecurityUtils EagleUser DistributedLock CacheProtectionUtil BaseEntity; do
  printf "%-22s %s\n" "$id" "$(find . -name "$id.java" -not -path '*/build/*' | head -1)"
done
```

---

# 四、自检清单

## 语言（Java 25）
- [ ] 新 DTO / 值对象 / 事件载荷用 `record`，未加 Lombok
- [ ] 封闭类型层级用 `sealed`；对 `sealed` 的 switch **不写 `default`**
- [ ] 类型判断用模式匹配，未出现 `instanceof` + 强转链
- [ ] 未使用 preview 特性（如 Structured Concurrency）

## 架构
- [ ] 分层依赖符合 `interfaces → application → domain ← infrastructure`
- [ ] 同服务跨模块同步读走「上游 OHS（`@NamedInterface`）+ 下游 ACL（`infrastructure/adapter`）」，核心域与 `base` 无反向依赖，下游 Controller 未透传上游 DTO
- [ ] 同服务跨模块异步通知走领域事件（`@NamedInterface("event")`），未旁路自建第二套推送/广播通道
- [ ] 跨服务协作走各业务域自有 HTTP ACL 客户端 + Outbox 集成事件（无点对点 HTTP 兜底），未 import 对方内部包
- [ ] 新模块声明 `@ApplicationModule`，对外包声明 `@NamedInterface`
- [ ] DTO 映射用 record 静态工厂或 `@Component` Mapper（无 MapStruct / `BeanUtils`）
- [ ] 事件由聚合根 `registerEvent()` 发出

## API / 异常
- [ ] 无新增 `@PreAuthorize("isAuthenticated()")` / `permitAll()`；公开接口在 yml `permit-paths`
- [ ] 响应不用 `ApiResult` 包装；创建返 `201`
- [ ] 请求 DTO 有 Bean Validation + `@Valid`
- [ ] `Pageable` 三注解齐全（`@ParameterObject` + `@Parameter` + `@PageableDefault`）
- [ ] 资源不存在抛 `toNotFoundException()` 而非 `toDomainException()`
- [ ] 新错误码号段不与台账冲突；i18n 双语（`messages_zh_CN.properties` / `messages_en.properties`）key 同步

## 数据
- [ ] 聚合间只存 ID；**无物理外键**
- [ ] 索引名含表名前缀、schema 内唯一
- [ ] 枚举字段 `EnumType.STRING`
- [ ] 表名前缀符合 `sys_`/`auth_`/`user_`
- [ ] 写操作有事务；`@Transactional` 内无远程调用，且不在事务提交前执行缓存失效
- [ ] 默认 `ddl-auto: validate`；新增或修改 `@Entity` 结构已同步新增 Flyway 迁移脚本

## 并发 / 事件 / 消息
- [ ] 领域事件处理器按分级选择：`@TransactionalEventListener(AFTER_COMMIT)`（纯 Redis/非 DB 操作不加 `@Transactional`，同服务跨域写库加 `REQUIRES_NEW`）；跨服务 Outbox 使用 `@Externalized` + `@OutboxHandler` 且失败重抛（无点对点 HTTP 兜底）；弱实时异步发 MQ 在主线程先提取 `ThreadLocal` 再 `@Async("taskExecutor")`
- [ ] 跨服务集成事件变更已执行 `updateEventContracts` 并跑通两侧 `IntegrationEventContractTest`
- [ ] MQ 消费幂等（用 `eventId`）；DLQ 有处理和告警
- [ ] 消费方自己声明 `XxxMessage`，未 import 生产方 `XxxIntegrationEvent`
- [ ] `ThreadLocal` / MDC 有 `try/finally` 清理
- [ ] 全仓纯 Servlet / WebMVC + 虚拟线程，未引入 WebFlux / Reactor 依赖；网关遵守 `09-gateway.md`

## 安全
- [ ] 当前用户走 `SecurityUtils.getCurrentUser()` 或 `@AuthenticationPrincipal EagleUser`，**未用 `Jwt`**
- [ ] 无明文密码 / 密钥 / Token；敏感配置 `ENC()`
- [ ] 日志中手机号、邮箱等经 `LogMask` 处理
- [ ] 自定义 `SecurityFilterChain` 已显式接 `EagleJwtAuthenticationConverter`

## Starter / 配置 / 依赖
- [ ] `@AutoConfiguration` + `AutoConfiguration.imports` 注册；条件注解齐全
- [ ] 无 `eagle.xxx.enabled` 总开关；starter 内 util 类已显式 `@Bean` 注册
- [ ] 配置走 `@ConfigurationProperties`，无 `@Value`
- [ ] 新依赖先进 BOM；本 PR 未夹带依赖升级

## 质量 / 内聚耦合（详见 `08-quality.md`）
- [ ] 新 DTO 是 `record`；无「new 空对象 + 逐字段 set」的分步装配
- [ ] 应用服务未做聚合内部状态判断（业务规则在领域层）
- [ ] Controller 未注入 `Repository`，方法体 ≤ 5 行
- [ ] 类 / 方法 / 参数未超规模硬上限（12 方法 / 50 行 / 5 参数）
- [ ] 未为单实现抽接口、未为"以后可能需要"预留参数或配置项
- [ ] 通用机制（重试 / 死信 / 线程池 / 序列化 / 调度）先确认过框架与已引入依赖不提供，才自己写；
      未绕开框架的装配路径（手动 new 掉 Boot 的 `*Factory` 会让对应 `spring.*` 配置整片失效）
- [ ] 进 starter 的代码不含业务领域名词
- [ ] 新增或修改的 Java `interface` 声明及公开方法已补齐中文 Javadoc（说明契约与边界），已通过 `./gradlew checkstyleMain`
- [ ] 本次改动删净了不再被调用的方法 / 字段 / import

---

# 五、PR 描述模板

```markdown
## 背景

## 变更内容

## 影响范围

## 自测
- [ ] `./gradlew :eagle-services:{svc}:test`
- [ ] `./gradlew build jacocoTestCoverageVerification`（公共变更或涉及 `*.domain.model` 分支覆盖率时）

## 风险与回滚

## 评审重点
```
