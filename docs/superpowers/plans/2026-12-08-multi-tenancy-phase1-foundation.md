# Eagle Cloud 多租户 Phase 1（底座内核与全链路透传）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在保持 `eagle.tenant.enabled=false`（默认关闭）零回归的前提下，完成多租户内核与全仓 7 个核心 Starter、Gateway 及 Monolith 入口的全链路上下文透传、Hibernate 7 `@TenantId` 基类与中间件命名空间隔离。

**Architecture:** 将零外部依赖的多租户内核（`com.eagle.common.tenant`）内置于 `eagle-common-starter`，由 `data-jpa`、`resource-server`、`restclient`、`amqp`、`redis`、`audit-log`、`idempotency` 及 Gateway / Monolith 原生感知；Hibernate 7 采用 `@TenantId` + `CurrentTenantIdentifierResolver`（关闭态恒返回 `"0"`，开启态未绑定返回 `__UNBOUND__` 实现读 fail-closed 并配合 `@PrePersist` 守卫拦截写入，平台跨租户经 `isRoot("__ROOT__")` 放行）。

**Tech Stack:** Java 25、Gradle 9.9.x、Spring Boot 4.2.0、Hibernate 7.4.x、Spring Security 7 / OAuth2 Resource Server、Jackson 3（`tools.jackson.*` + `com.fasterxml.jackson.annotation.*`）、Redisson / Spring Data Redis、Spring AMQP、Micrometer Context Propagation、H2（JPA 测试）、JSpecify NullAway。

**Spec:** [2026-12-08-multi-tenancy-design.md](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/docs/superpowers/specs/2026-12-08-multi-tenancy-design.md)（本计划覆盖第 1–4、6.1、7.1–7.6、9 节 Phase 1 范围；Phase 2–4 将在 Phase 1 验收后按阶段推进）。

## Global Constraints

- 所有新建生产包必须包含 `@NullMarked` 的 `package-info.java`（JSpecify），可空返回值/参数/字段显式标注 `@Nullable`，禁止冗余 `@NonNull`。
- 所有新建或修改的生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc（`checkstyleMain` 强制门禁）。
- JPA 实体禁止使用 `@Data` / `@Builder`（`AuditLogRecord` 仅保留既有注解，不新增违规）；`interfaces.dto` 顶层 DTO 必须为 Java `record`。
- 严禁引入 WebFlux / Reactor 依赖，严禁使用 `@Value("${...")` 注入配置（统一使用 `@ConfigurationProperties`）。
- 默认测试必须完全离线运行，不依赖真实 PostgreSQL / Redis / RabbitMQ / Consul；任何修改 `TenantContextHolder` 或 `TenantRuntime.configureForTest(...)` 的测试必须在 `@AfterEach` 调用 `TenantContextHolder.clear()` 与 `TenantRuntime.reset()`。
- 配置默认值锁定：`eagle.tenant.enabled = false`、`defaultTenantId = "0"`、`headerName = "X-Tenant-Id"`、`allowHeaderOverrideForSuperAdmin = true`、`globalCacheNames = {"dict", "sys:dict", "dict:type", "auth:blacklist"}`。
- `TenantIdValidator` 允许正则 `^[a-zA-Z0-9_-]{1,64}$`，且显式拒绝内部保留常量 `__ROOT__` 与 `__UNBOUND__`。

## Review Focus

1. 非法格式或保留字 `X-Tenant-Id`（如 `../etc`、`a:b`、`__ROOT__`、`__UNBOUND__`）进入网关/单体入口或资源服务器 → 必须拦截返回 HTTP 400（`TENANT_ID_INVALID`）（Pinned in Task 1 & Task 8）。
2. 已认证普通用户携带与 JWT `tenant_id` 不一致的合法 `X-Tenant-Id` → 必须返回 HTTP 403（`TENANT_HEADER_MISMATCH`）；仅当 `allowHeaderOverrideForSuperAdmin=true` 且主体持有 `ROLE_super_admin` 时允许覆盖（Pinned in Task 3）。
3. `enabled=true` 且线程未绑定租户访问 `@TenantId` 实体 → `findById`/`findAll` 返回空结果（fail-closed），`save` 触发 `@PrePersist` 抛 `TENANT_CONTEXT_MISSING`；同时非 `@TenantId` 全局实体读写不受影响（Pinned in Task 2）。
4. 单体同线程嵌套调度（`InProcessClientHttpRequestFactory` 与 `InMemoryDomainEventPublisher`）→ 子调用或事件消费完成后必须精准还原外层请求的 `TenantContextHolder`，绝不清空外层上下文（Pinned in Task 4 & Task 5）。
5. `enabled=false`（默认关闭）零回归 → `BaseEvent` JSON 不输出 `tenantId` 字段、`Redis` / `Idempotency` / `GatewayRateLimit` Key 格式与改造前逐字符一致、Hibernate 静默使用 `"0"`（Pinned in Tasks 1, 2, 6, 7, 8）。

---

### Task 1: `eagle-common-starter` 多租户内核、用户/事件模型扩展与异步传播

**Files:**
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/package-info.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantProperties.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantContext.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantContextErrorCode.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantIdValidator.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantContextHolder.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantRuntime.java`
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/EagleTenantAutoConfiguration.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
- Modify: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/constant/SecurityConstants.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/dto/EagleUser.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/event/BaseEvent.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/config/EagleContextPropagatingTaskDecorator.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/resources/messages_zh_CN.properties`
- Modify: `eagle-starter/eagle-common-starter/src/main/resources/messages_en.properties`
- Test: `eagle-starter/eagle-common-starter/src/test/java/com/eagle/common/tenant/TenantKernelTest.java`

**Interfaces:**
- Consumes: `ErrorCode`, `EagleContextPropagatingTaskDecorator`, `SecurityConstants`, `EagleUser`, `BaseEvent`
- Produces:
  - `TenantProperties` (`@ConfigurationProperties("eagle.tenant")`: `isEnabled()`, `getDefaultTenantId()`, `getHeaderName()`, `isAllowHeaderOverrideForSuperAdmin()`, `getGlobalCacheNames()`)
  - `TenantContext` (`record TenantContext(@Nullable String tenantId, boolean ignoreTenant)`)
  - `TenantContextErrorCode` (`TENANT_ID_INVALID(17001)`, `TENANT_HEADER_MISMATCH(17002)`, `TENANT_CONTEXT_MISSING(17003)`)
  - `TenantIdValidator` (`validate(String)`, `validateNullable(@Nullable String)`, `isValid(@Nullable String)`)
  - `TenantContextHolder` (`ROOT_TENANT_ID = "__ROOT__"`, `UNBOUND_TENANT_ID = "__UNBOUND__"`, `MDC_TENANT_ID = "tenantId"`, `setTenantId`, `getTenantId`, `isIgnoreTenant`, `capture`, `restore`, `clear`, `runAsTenant`, `runIgnoringTenant`)
  - `TenantRuntime` (`isEnabled()`, `getDefaultTenantId()`, `getHeaderName()`, `isAllowHeaderOverrideForSuperAdmin()`, `isGlobalCache(String)`, `configureForTest(TenantProperties)`, `reset()`)
  - `SecurityConstants.DETAILS_TENANT_ID = "tenant_id"`
  - `EagleUser.getTenantId()` (`@Nullable String`)
  - `BaseEvent.getTenantId()` / `setTenantId(@Nullable String)`

- [ ] **Step 1: Write failing tests in `TenantKernelTest.java`**

断言以下场景：
1. `shouldRejectInvalidOrReservedTenantIds`: `TenantIdValidator.validate` 对 `"acme_01"` 放行，对 `"../etc"`、`"a:b"`、`"__ROOT__"`、`"__UNBOUND__"`、空串与超 64 字符抛出 `DomainException`（`errorCode == TENANT_ID_INVALID`）。
2. `shouldIsolateAndRestoreNestedTenantContexts`: 外层 `runAsTenant("t1", ...)` 内部嵌套 `runAsTenant("t2", ...)` 与 `runIgnoringTenant(...)`，验证内层 `getTenantId()` / `isIgnoreTenant()` / `MDC.get("tenantId")`，退出内层后恢复 `"t1"`，退出外层后清空。
3. `shouldPropagateTenantContextAcrossAsyncDecorator`: 启用 `TenantRuntime` 后，`EagleContextPropagatingTaskDecorator.decorate` 捕获主线程 `"t1"` 及 `ignoreTenant` 状态，在工作线程（事先已有 `"t-old"`）恢复 `"t1"` 并在执行后精确还原 `"t-old"`。
4. `shouldRespectDisabledModeInBaseEventAndKeepJsonOmitted`: `enabled=false` 时即使 `TenantContextHolder` 绑定 `"t1"`，`new TestEvent()` 的 `tenantId` 仍为 `null` 且 Jackson 3 序列化不包含 `"tenantId"`；`enabled=true` 时自动捕获 `"t1"` 并序列化 `"tenantId":"t1"`。
5. `shouldExposeDefaultPropertiesAndPreserveLegacyEagleUserConstructors`: 验证 `TenantProperties` 默认值与 `EagleUser` 旧 7 参构造器返回 `getTenantId() == null`。

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew :eagle-starter:eagle-common-starter:test --tests "com.eagle.common.tenant.TenantKernelTest"`
Expected: FAIL with compilation error (missing `com.eagle.common.tenant.*` classes).

- [ ] **Step 3: Implement tenant kernel, i18n, `SecurityConstants`, `EagleUser`, `BaseEvent`, and `EagleContextPropagatingTaskDecorator`**

1. 在 `com.eagle.common.tenant` 创建 `@NullMarked package-info.java`、`TenantProperties`、`TenantContext`、`TenantContextErrorCode`（17001/17002/17003，补充 `messages_zh_CN.properties` 与 `messages_en.properties` 成对 key）、`TenantIdValidator`、`TenantContextHolder`（同步维护 `MDC.put/remove("tenantId")`）、`TenantRuntime`（`volatile TenantProperties`，默认 `new TenantProperties()`）、`EagleTenantAutoConfiguration`（注入 `TenantProperties` 刷新 `TenantRuntime`，并在类路径存在 `io.micrometer.context.ContextRegistry` 时注册 `ThreadLocalAccessor<TenantContext>`），将该类注册进 `AutoConfiguration.imports`。
2. `SecurityConstants` 增加 `public static final String DETAILS_TENANT_ID = "tenant_id";`。
3. `EagleUser` 新增 `@Nullable String tenantId` 字段及带 `tenantId` 的 8 参 / 12 参构造器；既有 7 参 / 11 参构造器委托新构造器传入 `null`。
4. `BaseEvent` 新增 `@JsonInclude(JsonInclude.Include.NON_NULL) private @Nullable String tenantId;`；在无参构造器中仅当 `TenantRuntime.isEnabled()` 时读取 `TenantContextHolder.getTenantId()` 赋值。
5. `EagleContextPropagatingTaskDecorator` 同步捕获/恢复/还原 `TenantContextHolder.capture()`。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-common-starter:checkstyleMain :eagle-starter:eagle-common-starter:test`
Expected: PASS (`BUILD SUCCESSFUL`).

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-common-starter
git commit -m "feat(common): add tenant context kernel and async propagation"
```

---

### Task 2: `eagle-data-jpa-starter` Hibernate 7 `@TenantId` 基类、解析器与共享表兼容

**Files:**
- Create: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/base/TenantBaseAggregateRoot.java`
- Create: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/base/TenantAuditableEntity.java`
- Create: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/base/TenantBaseEntity.java`
- Create: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/tenant/package-info.java`
- Create: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/tenant/EagleTenantIdentifierResolver.java`
- Modify: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/config/JpaConfig.java`
- Modify: `eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/flyway/IdempotentSharedTableResourceProvider.java`
- Test: `eagle-starter/eagle-data-jpa-starter/src/test/java/com/eagle/datajpa/tenant/HibernateTenantIsolationTest.java`
- Test: `eagle-starter/eagle-data-jpa-starter/src/test/java/com/eagle/datajpa/flyway/IdempotentSharedTableResourceProviderTest.java` (extend or create if absent)

**Interfaces:**
- Consumes: `TenantContextHolder`, `TenantRuntime`, `TenantContextErrorCode`, `BaseAggregateRoot`, `AuditableEntity`, `BaseEntity`
- Produces:
  - `@MappedSuperclass` `TenantBaseAggregateRoot<T>` / `TenantAuditableEntity` / `TenantBaseEntity`（提供 `@TenantId private String tenantId`、`getTenantId()`、无 public setter、`@PrePersist` 写入守卫）
  - `EagleTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String>`（`resolveCurrentTenantIdentifier()`, `validateExistingCurrentSessions()`, `isRoot(String)`）

- [ ] **Step 1: Write failing H2 Hibernate 7 integration tests in `HibernateTenantIsolationTest.java`**

使用 `@DataJpaTest` + H2 内存库测试实体（一个继承 `TenantBaseAggregateRoot` 的租户实体，一个继承 `BaseAggregateRoot` 的全局实体），断言：
1. `shouldBindDefaultTenantWhenDisabled`: `enabled=false` 时保存与查询均落入 `"0"`，跨线程切 `TenantContextHolder` 仍读写 `"0"`。
2. `shouldIsolateByTenantOnFindByIdFindAllAndDeleteWhenEnabled`: `enabled=true` 时，在 `"t1"` 保存的记录在 `"t2"` 下调用 `findById` 返回 `Optional.empty()`、`findAll` 为空；`deleteById` 不影响 `"t1"` 数据。
3. `shouldFailClosedWhenUnboundAndAllowGlobalEntities`: `enabled=true` 且无上下文时，租户实体 `findAll`/`findById` 返回空，但 `save` 抛出 `ForbiddenException`（`errorCode == TENANT_CONTEXT_MISSING`）；全局非 `@TenantId` 实体仍可正常查询与保存。
4. `shouldBypassFilterWhenRunningIgnoringTenant`: 在 `TenantContextHolder.runIgnoringTenant(...)` 中 `findAll` 返回 `"t1"` 与 `"t2"` 全部数据。
5. `IdempotentSharedTableResourceProvider.normalizeSharedDdl` 将 `create index idx_audit_log_tenant` 改写为 `create index if not exists idx_audit_log_tenant`。

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew :eagle-starter:eagle-data-jpa-starter:test --tests "com.eagle.datajpa.tenant.HibernateTenantIsolationTest"`
Expected: FAIL with compilation error (`TenantBaseAggregateRoot` / `EagleTenantIdentifierResolver` missing).

- [ ] **Step 3: Implement tenant base entities, `EagleTenantIdentifierResolver`, `JpaConfig` wiring, and `IdempotentSharedTableResourceProvider` regex update**

1. 实现 `TenantBaseAggregateRoot<T>`、`TenantAuditableEntity`、`TenantBaseEntity`（统一抽取包级辅助方法执行 `@PrePersist` 守卫逻辑，避免三处重复：`enabled=true` 且 `tenantId` 为空或为 `UNBOUND_TENANT_ID` / `ROOT_TENANT_ID` 时抛 `TENANT_CONTEXT_MISSING.toForbiddenException()`；`enabled=false` 且为 null 时设 `defaultTenantId`）。注意不提供 `setTenantId` public setter。
2. 实现 `EagleTenantIdentifierResolver` 并通过 `JpaConfig` 注册 `@Bean` 且在 `eagleHibernatePropertiesConfigurer` 写入 `AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER`。
3. 更新 `IdempotentSharedTableResourceProvider.CREATE_AUDIT_INDEX` 正则补充 `|idx_audit_log_tenant`。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-data-jpa-starter:checkstyleMain :eagle-starter:eagle-data-jpa-starter:test`
Expected: PASS (`BUILD SUCCESSFUL`).

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-data-jpa-starter
git commit -m "feat(data-jpa): add Hibernate 7 @TenantId base entities and resolver"
```

---

### Task 3: `eagle-resource-server-starter` JWT 解析、`TenantContextFilter`、`RoleHierarchy` 与 `@eagleAuthz`

**Files:**
- Create: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/TenantContextFilter.java`
- Create: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/EagleAuthorizationExpressions.java`
- Modify: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/EagleJwtAuthenticationConverter.java`
- Modify: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/ResourceServerAutoConfiguration.java`
- Modify: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/ResourceServerSecurityConfig.java`
- Modify: `eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/InternalServiceSecurity.java`
- Test: `eagle-starter/eagle-resource-server-starter/src/test/java/com/eagle/resource/server/config/TenantContextFilterTest.java`
- Test: `eagle-starter/eagle-resource-server-starter/src/test/java/com/eagle/resource/server/config/EagleJwtAuthenticationConverterTest.java`

**Interfaces:**
- Consumes: `SecurityConstants.DETAILS_TENANT_ID`, `EagleUser`, `TenantRuntime`, `TenantContextHolder`, `TenantIdValidator`, `TenantContextErrorCode`, `ErrorResult`
- Produces:
  - `EagleJwtAuthenticationConverter.convert(Jwt)`（`enabled=true` 时解析并校验 `tenant_id` claim 写入 `EagleUser`）
  - `TenantContextFilter extends OncePerRequestFilter`（在 `BearerTokenAuthenticationFilter` 后挂载；提取并还原快照）
  - `RoleHierarchy` Bean（`ROLE_super_admin > ROLE_admin\nROLE_admin > ROLE_user`）
  - `EagleAuthorizationExpressions`（Bean 名 `"eagleAuthz"`：`isPlatformAdmin()`，读取 `SecurityContextHolder` 当前认证主体）

- [ ] **Step 1: Write failing tests in `TenantContextFilterTest.java` and `EagleJwtAuthenticationConverterTest.java`**

断言：
1. `EagleJwtAuthenticationConverter`: `enabled=true` 且 JWT 含 `tenant_id="t1"` 时 `EagleUser.getTenantId()` 为 `"t1"`；非法 `tenant_id` 抛 `InvalidBearerTokenException`；`enabled=false` 时忽略该 claim。
2. `TenantContextFilter`:
   - `enabled=false` 时直接放行且不写入 `TenantContextHolder`。
   - `enabled=true` + `EagleAuthentication(tenantId="t1")` 无 Header → 过滤链内 `TenantContextHolder.getTenantId() == "t1"`，结束后清空。
   - `enabled=true` + 普通用户 JWT `"t1"` + Header `"t2"` → HTTP 403 JSON（`errorCode == 17002`）。
   - `enabled=true` + `ROLE_super_admin` JWT `"0"` + Header `"t2"` → `allowHeaderOverrideForSuperAdmin=true` 时切入 `"t2"`；`false` 时 403。
   - `enabled=true` + 非法格式 Header `"../x"` → HTTP 400 JSON（`errorCode == 17001`）。
   - `enabled=true` + `JwtAuthenticationToken`（`token_use=service`）+ Header `"t2"` → 采纳 `"t2"`；匿名请求 + Header `"t2"` → 链内 `TenantContextHolder.getTenantId() == null`。
   - 外层预先存在 `"t-outer"` 时，过滤完毕精确恢复 `"t-outer"`。
3. `EagleAuthorizationExpressions.isPlatformAdmin`: `enabled=false` 时 `ROLE_admin` 与 `ROLE_super_admin` 均返回 `true`；`enabled=true` 时仅 `ROLE_super_admin` 返回 `true`，`ROLE_admin` 返回 `false`。

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :eagle-starter:eagle-resource-server-starter:test`
Expected: FAIL with compilation error.

- [ ] **Step 3: Implement `EagleJwtAuthenticationConverter`, `TenantContextFilter`, `EagleAuthorizationExpressions`, `RoleHierarchy`, and filter chain wiring**

1. `EagleJwtAuthenticationConverter` 提取 `SecurityConstants.DETAILS_TENANT_ID`（`enabled=true` 且非空时调 `TenantIdValidator.validate`，非法抛 `InvalidBearerTokenException`）。
2. `TenantContextFilter` 接收 `ObjectMapper`（或按需构造）与 `TenantContextFilter` 在 `BearerTokenAuthenticationFilter.class` 之后挂载到 `ResourceServerSecurityConfig.userSecurityFilterChain` 与 `InternalServiceSecurity.configure`；执行前后用 `TenantContextHolder.capture()` / `restore()` 保护（若无外层则清空）。
3. `ResourceServerAutoConfiguration` 导入 `EagleAuthorizationExpressions` 与注册 `@Bean RoleHierarchy`（`RoleHierarchyImpl.fromHierarchy("ROLE_super_admin > ROLE_admin\nROLE_admin > ROLE_user")`）。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-resource-server-starter:checkstyleMain :eagle-starter:eagle-resource-server-starter:test`
Expected: PASS (`BUILD SUCCESSFUL`).

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-resource-server-starter
git commit -m "feat(resource-server): bind tenant context from JWT and add platform authz"
```

---

### Task 4: `eagle-restclient-starter` 出站透传与单体进程内上下文隔离

**Files:**
- Modify: `eagle-starter/eagle-restclient-starter/src/main/java/com/eagle/http/client/interceptor/PropagatingHeadersClientHttpRequestInterceptor.java`
- Modify: `eagle-starter/eagle-restclient-starter/src/main/java/com/eagle/http/client/support/InProcessClientHttpRequestFactory.java`
- Test: `eagle-starter/eagle-restclient-starter/src/test/java/com/eagle/http/client/interceptor/PropagatingHeadersTenantTest.java`
- Test: `eagle-starter/eagle-restclient-starter/src/test/java/com/eagle/http/client/support/InProcessClientHttpRequestFactoryTenantTest.java`

**Interfaces:**
- Consumes: `TenantRuntime`, `TenantContextHolder`, `TenantIdValidator`
- Produces:
  - `PropagatingHeadersClientHttpRequestInterceptor`: 注入/清洗动态 `TenantRuntime.getHeaderName()`
  - `InProcessClientHttpRequestFactory`: 隔离并还原 `TenantContextHolder` 快照

- [ ] **Step 1: Write failing tests**

1. `PropagatingHeadersTenantTest`:
   - `enabled=true` 且异步线程（无 `RequestContextHolder`）`TenantContextHolder` 绑定 `"t1"` → 出站请求携带 `X-Tenant-Id: t1`。
   - `enabled=true` 且外层 `HttpServletRequest` 带 `X-Tenant-Id: t-inbound`，但当前线程处于 `runIgnoringTenant`（或未绑定）→ 出站头移除 `X-Tenant-Id`。
   - `enabled=false` → 保持 `HttpClientProperties.propagatedHeaders` 原行为，不主动注入 `TenantContextHolder`。
2. `InProcessClientHttpRequestFactoryTenantTest`:
   - 外层线程 `TenantContextHolder` 为 `"t-outer"`，内部 `DispatcherServlet` 调无 `X-Tenant-Id` 头请求 → `DispatcherServlet` 内部读到 `getTenantId() == null`，返回后外层恢复 `"t-outer"`。
   - 出站携带 `X-Tenant-Id: t-inner` → `DispatcherServlet` 内部读到 `"t-inner"`，返回后外层恢复 `"t-outer"`。

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :eagle-starter:eagle-restclient-starter:test --tests "*TenantTest"`
Expected: FAIL.

- [ ] **Step 3: Implement interceptor & in-process isolation**

1. `PropagatingHeadersClientHttpRequestInterceptor.intercept`: 若 `TenantRuntime.isEnabled()`，在入站头拷贝循环后，按 `TenantContextHolder` 权威覆盖或 `remove(headerName)`（仅真实有效租户 ID 写入，否则移除）。
2. `InProcessClientHttpRequestFactory.executeInternal`: 参照 `SecurityContextIsolator` 增加 `TenantContextHolder.capture()` 保存与 `finally` 还原；若 `TenantRuntime.isEnabled()` 且出站 `HttpHeaders` 含有效 `X-Tenant-Id`（`TenantIdValidator.isValid`），在 `servlet.service(...)` 期间写入 `TenantContextHolder`，否则 `clear()`。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-restclient-starter:checkstyleMain :eagle-starter:eagle-restclient-starter:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-restclient-starter
git commit -m "feat(restclient): propagate tenant context and isolate in-process dispatch"
```

---

### Task 5: `eagle-amqp-starter` 发布/消费透传与单体内存派发隔离

**Files:**
- Modify: `eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/RabbitDomainEventPublisher.java`
- Modify: `eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisher.java`
- Modify: `eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/AmqpMessageDispatcher.java`
- Test: `eagle-starter/eagle-amqp-starter/src/test/java/com/eagle/amqp/support/AmqpTenantPropagationTest.java`

**Interfaces:**
- Consumes: `BaseEvent.getTenantId()`, `TenantRuntime`, `TenantContextHolder`, `TenantIdValidator`
- Produces: 发送端写入 `X-Tenant-Id` AMQP Header；消费端 `AmqpMessageDispatcher.dispatch` 自动装填并在 `finally` 精确恢复外层 `TenantContext`

- [ ] **Step 1: Write failing tests in `AmqpTenantPropagationTest.java`**

断言：
1. `RabbitDomainEventPublisher` 与 `InMemoryDomainEventPublisher` 在 `enabled=true` 且事件或线程带 `"t1"` 时，向 `MessageProperties` 写入 `X-Tenant-Id: t1`。
2. `AmqpMessageDispatcher.dispatch`：
   - 事件 JSON 带 `tenantId="t1"` 时，监听器 `handle` 内部 `TenantContextHolder.getTenantId()` 为 `"t1"`，结束后恢复外层上下文（测试预置 `"t-outer"` 验证嵌套安全）。
   - 事件无 `tenantId` 但 AMQP Header 带 `"t2"` 时，兜底解析 `"t2"`。
   - 全局事件（两者均无租户）在外层预先存在 `"t-outer"` 时，监听器内部为 `null`（未污染），结束后恢复 `"t-outer"`。
   - DLQ 监听器 `dispatchDeadLetter` 同样恢复消息来源租户。

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew :eagle-starter:eagle-amqp-starter:test --tests "*AmqpTenantPropagationTest"`
Expected: FAIL.

- [ ] **Step 3: Implement header writing and dispatcher context isolation**

提取小工具或包级私有静态方法避免 `RabbitDomainEventPublisher` 与 `InMemoryDomainEventPublisher` 重复 Header 拼装；`AmqpMessageDispatcher.dispatch` 使用 `TenantContextHolder.capture()` / `restore()` 配合 `TenantIdValidator.validateNullable(...)`。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-amqp-starter:checkstyleMain :eagle-starter:eagle-amqp-starter:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-amqp-starter
git commit -m "feat(amqp): propagate and isolate tenant context across publishers and dispatchers"
```

---

### Task 6: `eagle-redis-starter` 缓存、分布式锁、击穿防护与限流隔离

**Files:**
- Create: `eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/util/TenantRedisKeyResolver.java`
- Modify: `eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/config/RedisCacheConfig.java`
- Modify: `eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/lock/RedisDistributedLock.java`
- Modify: `eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/util/CacheProtectionUtil.java`
- Modify: `eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/util/RedisRateLimiter.java`
- Test: `eagle-starter/eagle-redis-starter/src/test/java/com/eagle/redis/util/TenantRedisKeyResolverTest.java`

**Interfaces:**
- Consumes: `TenantRuntime`, `TenantContextHolder`
- Produces: `TenantRedisKeyResolver.qualify(String)` & `TenantRedisKeyResolver.cacheKeyPrefix(String keyPrefix)`

- [ ] **Step 1: Write failing tests in `TenantRedisKeyResolverTest.java`**

断言：
1. `enabled=false` 时 `cacheKeyPrefix("eagle:")` 对 `"USER"` 返回 `"eagle:USER::"`，`qualify("order:1")` 返回 `"order:1"`。
2. `enabled=true` 且租户 `"t1"` 时：
   - 普通缓存 `"USER"` → `"eagle:t:t1:USER::"`；
   - 白名单全局缓存 `"dict"` → `"eagle:dict::"`；
   - 未绑定租户时普通缓存 `"USER"` → `"eagle:t:__UNBOUND__:USER::"`（防止撞 `"0"`）；
   - `qualify("order:1")` → `"t:t1:order:1"`，`qualify("global:cfg")` → `"global:cfg"`（`global:` 前缀豁免）；
   - `RedisDistributedLock`、`CacheProtectionUtil`、`RedisRateLimiter`（Mockito 验证传入 Redisson / RedisTemplate 的 key 分别为 `"lock:t:t1:k"`、`"t:t1:k"` + `"eagle:mutex:t:t1:k"`、`"rate_limit:t:t1:k"`）。

- [ ] **Step 2: Run test to verify failure**

Run: `./gradlew :eagle-starter:eagle-redis-starter:test --tests "*TenantRedisKeyResolverTest"`
Expected: FAIL.

- [ ] **Step 3: Implement `TenantRedisKeyResolver` and integrate into `RedisCacheConfig`, `RedisDistributedLock`, `CacheProtectionUtil`, and `RedisRateLimiter`**

注意 `RedisCacheConfig.buildCacheConfig` 使用动态 `CacheKeyPrefix` lambda（运行时求值，不可在启动期写死）。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-redis-starter:checkstyleMain :eagle-starter:eagle-redis-starter:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-redis-starter
git commit -m "feat(redis): isolate cache, locks, protection, and rate limiter keys by tenant"
```

---

### Task 7: `eagle-audit-log-starter` 与 `eagle-idempotency-starter` 租户隔离及审计表 SQL 同步

**Files:**
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/model/AuditLogEntry.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/model/AuditLogRecord.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/interfaces/dto/AuditLogResponse.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/interfaces/dto/AuditLogQueryRequest.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/repository/AuditLogSpecification.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/aspect/AuditLogAspect.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/java/com/eagle/audit/application/AuditLogApplicationService.java`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/resources/db/audit/postgresql/V202612040001__create_eagle_audit_log.sql`
- Modify: `eagle-starter/eagle-audit-log-starter/src/main/resources/db/audit/mysql/V202612040001__create_eagle_audit_log.sql`
- Create: `eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612080001__add_audit_log_tenant_id.sql`
- Create: `eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612080001__add_audit_log_tenant_id.sql`
- Modify: `eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/aspect/IdempotencyAspect.java`
- Modify: `eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/controller/IdempotencyTokenController.java`
- Test: `eagle-starter/eagle-audit-log-starter/src/test/java/com/eagle/audit/TenantAuditLogTest.java`
- Test: `eagle-starter/eagle-idempotency-starter/src/test/java/com/eagle/idempotency/aspect/IdempotencyTenantIsolationTest.java`

**Interfaces:**
- Consumes: `TenantRuntime`, `TenantContextHolder`, `EagleAuthorizationExpressions`（或直接判定 `ROLE_super_admin` 权限）
- Produces:
  - `AuditLogRecord` 含 `tenantId` (`nullable=false, length=64`) 及 `idx_audit_log_tenant (tenant_id, occurred_at)`
  - `IdempotencyAspect` & `IdempotencyTokenController` 在 `enabled=true` 时 Key 为 `{prefix}t:{tenantId}:token|result|biz:...`

- [ ] **Step 1: Write failing tests in `TenantAuditLogTest.java` and `IdempotencyTenantIsolationTest.java`**

断言：
1. `AuditLogAspect`：`enabled=true` 且绑定 `"t1"` 时填充 `entry.getTenantId() == "t1"`；`enabled=false` 或未绑定时填充 `"0"`。
2. `AuditLogApplicationService`：`enabled=true` 且普通 `admin` 绑定 `"t1"` 时，即使请求传 `tenantId="t2"` 仍强制限定 `tenantId="t1"`；`ROLE_super_admin` 传 `tenantId="t2"` 或不传时可按条件/跨租户查询；`getById` 对非当前租户记录返回 `Optional.empty()`（非 `super_admin`）。
3. `IdempotencyTokenController` + `IdempotencyAspect`：`enabled=true` 绑定 `"t1"` 时读写 `eagle:idempotency:t:t1:token:...` 与 `:biz:...`；`enabled=false` 保持 `eagle:idempotency:token:...`。

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :eagle-starter:eagle-audit-log-starter:test --tests "*TenantAuditLogTest" :eagle-starter:eagle-idempotency-starter:test --tests "*IdempotencyTenantIsolationTest"`
Expected: FAIL.

- [ ] **Step 3: Implement audit-log tenant field, query filtering, SQL migrations, and idempotency key isolation**

1. 更新 `AuditLogEntry`、`AuditLogRecord`（注意 `idx_audit_log_tenant` 与两服务 `V202612080001__add_audit_log_tenant_id.sql` 对齐：`ALTER TABLE eagle_audit_log ADD COLUMN IF NOT EXISTS tenant_id varchar(64) not null default '0'; CREATE INDEX IF NOT EXISTS idx_audit_log_tenant on eagle_audit_log (tenant_id, occurred_at);`）、`AuditLogResponse`、`AuditLogQueryRequest`、`AuditLogSpecification.tenantIdEquals`、`AuditLogAspect`、`AuditLogApplicationService`（判定 `ROLE_super_admin` 时通过 `ClassUtils.isPresent` 懒加载 Security 上下文，保持 `spring-security` 可选）。
2. 抽取 `IdempotencyAspect` 与 `IdempotencyTokenController` 共用前缀辅助方法，当 `TenantRuntime.isEnabled()` 拼入 `t:{tenantId}:`（未绑定使用 `UNBOUND_TENANT_ID`）。

- [ ] **Step 4: Run tests and checkstyle**

Run: `./gradlew :eagle-starter:eagle-audit-log-starter:checkstyleMain :eagle-starter:eagle-audit-log-starter:test :eagle-starter:eagle-idempotency-starter:checkstyleMain :eagle-starter:eagle-idempotency-starter:test`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-audit-log-starter eagle-starter/eagle-idempotency-starter eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612080001__add_audit_log_tenant_id.sql eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612080001__add_audit_log_tenant_id.sql
git commit -m "feat(audit,idempotency): restore audit tenant_id and isolate idempotency keys"
```

---

### Task 8: Gateway & Monolith 入口头校验、网关限流租户维度与全仓验收

**Files:**
- Create: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantHeaderValidationFilter.java`
- Modify: `eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/monolith/MonolithWebAutoConfiguration.java`
- Create: `eagle-services/eagle-gateway-service/src/main/java/com/eagle/gateway/filter/GatewayTenantHeaderFilter.java`
- Modify: `eagle-services/eagle-gateway-service/src/main/java/com/eagle/gateway/filter/GatewayRateLimitFilter.java`
- Test: `eagle-starter/eagle-common-starter/src/test/java/com/eagle/common/tenant/TenantHeaderValidationFilterTest.java`
- Test: `eagle-services/eagle-gateway-service/src/test/java/com/eagle/gateway/filter/GatewayTenantFilterTest.java`

**Interfaces:**
- Consumes: `TenantRuntime`, `TenantIdValidator`, `TenantContextErrorCode`, `SecurityConstants.DETAILS_TENANT_ID`, `ErrorResult`
- Produces:
  - `TenantHeaderValidationFilter`（复用校验逻辑，由 Monolith 注册为 `Ordered.HIGHEST_PRECEDENCE + 7`，位于 `MonolithPrefixStripFilter(+6)` 之后）
  - `GatewayTenantHeaderFilter`（Gateway `Ordered.HIGHEST_PRECEDENCE + 7`，位于 `RequestEnrichmentFilter(+5)` 之后、`GatewayIpBlacklistFilter(+8)` 之前，遵守 `09-gateway.md` 顺序契约）
  - `GatewayRateLimitFilter`: `enabled=true` 且 JWT 含合法 `tenant_id` 时在 `IP`/`USER`/`API_KEY` 维度拼入 `t:{tenantId}:`

- [ ] **Step 1: Write failing tests in `TenantHeaderValidationFilterTest.java` and `GatewayTenantFilterTest.java`**

断言：
1. `TenantHeaderValidationFilter` / `GatewayTenantHeaderFilter`：
   - `enabled=false` 时即使带非法头也直接放行。
   - `enabled=true` 时合法头 `"acme-1"` 放行；非法头 `"../bad"` 或 `"__ROOT__"` 直接拦截返回 HTTP 400 JSON（`errorCode == 17001`）。
2. `GatewayRateLimitFilter`：
   - `enabled=false` 时 Redis Key 仍为 `gateway:rl:{bucket}:{ip}`；
   - `enabled=true` 且 Bearer JWT payload 含 `"tenant_id":"t1"` 时，Redis Key 变为 `gateway:rl:{bucket}:t:t1:{dimensionKey}`（`GLOBAL` 维度保持全局不变）。

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :eagle-starter:eagle-common-starter:test --tests "*TenantHeaderValidationFilterTest" :eagle-services:eagle-gateway-service:test --tests "*GatewayTenantFilterTest"`
Expected: FAIL.

- [ ] **Step 3: Implement header validation filter, Monolith wiring, Gateway filter, and `GatewayRateLimitFilter` tenant dimension**

1. 在 `eagle-common-starter` 编写 `TenantHeaderValidationFilter`（接受 `ObjectMapper` 与 `Supplier<Boolean> enabledSupplier` / `TenantRuntime`），在 `MonolithWebAutoConfiguration` 注册为 Bean（`order = Ordered.HIGHEST_PRECEDENCE + 7`）。
2. 在 `eagle-gateway-service` 新增 `GatewayTenantHeaderFilter`（继承或委托 `TenantHeaderValidationFilter`，`getOrder() = Ordered.HIGHEST_PRECEDENCE + 7`，保持在 `RequestEnrichmentFilter(+5)` 之后、`GatewayIpBlacklistFilter(+8)` 与 `InternalPathBlockingFilter(+10)` 之前）。
3. `GatewayRateLimitFilter` 解析 JWT payload 的 `tenant_id`（仅在 `TenantRuntime.isEnabled()` 且格式合法时将 `t:{tenantId}:` 拼入非 `GLOBAL` 的 `dimensionKey`）。

- [ ] **Step 4: Run full repo Phase 1 verification suite**

Run:
```bash
./gradlew checkstyleMain
./gradlew build jacocoTestCoverageVerification
```
Expected: ALL modules compile, pass Checkstyle, ArchUnit, Modulith tests, unit tests, and JaCoCo branch coverage checks (`BUILD SUCCESSFUL`).

- [ ] **Step 5: Commit**

```bash
git add eagle-starter/eagle-common-starter eagle-services/eagle-gateway-service
git commit -m "feat(gateway,monolith): validate tenant header and scope gateway rate limits"
```
