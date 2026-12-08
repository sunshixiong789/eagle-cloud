# Eagle Cloud 多租户 Phase 2（租户领域模型、成员角色与认证切换闭环）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 `eagle-system-service` 落地 `tenant` Modulith 模块（含 `sys_tenant`、`sys_tenant_member`、`sys_tenant_member_role`、存量 `"0"` 回填与 `sys_role` 列级隔离）及 `userrole` 租户联动，并在 `eagle-auth-service` 打通 JWT `tenant_id` 签发、`refresh_token` 租户复核、`tenant_switch` 切换授权及平台级超管权限收敛。

**Architecture:** `eagle-auth-service` 保持纯粹全局身份账号（`auth_account` 不加 `tenant_id`），登录与切换租户时经 `/internal/authorization/{accountId}?tenantId=...` 由 `eagle-system-service` 校验租户可用性与成员资格并返回目标租户角色；`eagle-system-service` 内 `userrole -> tenant` 严格单向依赖（消费 `tenant::query`、`tenant::event`、`tenant::port`），`enabled=false` 时对 `"0"` 租户成员保持同步双写以保障开关无痛切换。

**Tech Stack:** Java 25、Gradle 9.9.x、Spring Boot 4.2.0、Spring Modulith 2.2.0、Spring Authorization Server 2.x、Hibernate 7.4.x (`@TenantId`)、Flyway、Jackson 3、JSpecify NullAway、ArchUnit、JaCoCo。

**Spec:** [2026-12-08-multi-tenancy-design.md](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/docs/superpowers/specs/2026-12-08-multi-tenancy-design.md)（本计划覆盖第 4.3、5、6、8.1.1、8.2 节及第 9 节 Phase 2 范围；其余业务表迁移与 OSS/WebSocket 隔离在 Phase 3 完成）。

## Global Constraints

- 所有新建生产包必须包含 `@NullMarked` 的 `package-info.java`（JSpecify），可空值显式标注 `@Nullable`，禁止冗余 `@NonNull`。
- 所有生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc（`checkstyleMain` 强制门禁）。
- JPA 实体禁止 `@Data` / `@Builder`；聚合根禁止暴露 public `setXxx` 方法（`AbstractLayeredArchitectureTest`）。
- `interfaces.dto` 顶层 DTO 必须为 Java `record`。
- 所有 `@ElementCollection` / `@CollectionTable` / `@JoinColumn` 必须显式声明 `foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)`，JPA `@Index` 名称必须在服务内全局唯一。
- 同服务内 `ErrorCode` 数字码不得重复，且必须成对维护 `*_zh_CN.properties` 与 `*_en.properties`（`AbstractLayeredArchitectureTest`）。
- `*.domain.model` 包分支覆盖率必须 ≥ 60%（`jacocoTestCoverageVerification`）。
- 任何修改 `TenantContextHolder`、`TenantRuntime` 或 `SecurityContextHolder` 的测试必须在 `@AfterEach` 清理恢复。
- `enabled=false` 默认行为与现有跨服务契约（`InternalApiContractTest`、`IntegrationEventContractTest`）必须保持 100% 向后兼容；新增可选契约字段使用 `@JsonInclude(JsonInclude.Include.NON_NULL)` 并保留旧构造器。

## Review Focus

1. 新租户创建触发 `TenantCreatedEvent` 时仅预置 `admin` 与 `user` 角色（**绝不预置 `super_admin`**），且 `TenantRoleValidationAdapter` 拒绝为非默认租户成员分配 `super_admin` 或跨租户角色 ID（Pinned in Task 1 & Task 3）。
2. `enabled=true` 时，普通用户指定未加入或已停用/已过期的租户登录或调用 `tenant_switch` 必须被拒绝（HTTP 403 / OAuth2 `access_denied`），**不得降级命中 Redis 缓存**；平台 `super_admin` 切入任意可用租户放行（Pinned in Task 2, Task 4 & Task 5）。
3. `refresh_token` 续期时必须读取上一版 Access Token 的 `tenant_id` 重新校验租户可用性与成员状态；租户停用或成员禁用后 refresh 立即失败（Pinned in Task 4）。
4. `enabled=false` 期间新用户注册与角色分配同步双写默认租户 `"0"` 的 `sys_tenant_member` / `sys_tenant_member_role`，且 Flyway 脚本自动回填存量用户（Pinned in Task 1 & Task 3）。
5. 开启多租户后，平台全局端点（`OAuthClientController`、`BlacklistController`、`AccountController` 冻结解锁、`DictController` 写接口、`MonitorController.listServices()`、`PUT /users/{id}`、`/actuator/**`）拦截租户 `ROLE_admin`（403）且放行 `ROLE_super_admin`；关闭态 `ROLE_admin` 零回归放行（Pinned in Task 6）。

---

### Task 1: `eagle-system-service` `tenant` 模块领域模型、Flyway 迁移与 `sys_role` 多租户切换

**Files:**
- Create: `eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612080002__add_tenant_module_and_role_isolation.sql`
- Modify: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/domain/model/Role.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/enums/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/enums/TenantStatus.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/enums/TenantMemberStatus.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/enums/TenantErrorCode.java`
- Create: `eagle-services/eagle-system-service/src/main/resources/i18n/tenant-messages_zh_CN.properties`
- Create: `eagle-services/eagle-system-service/src/main/resources/i18n/tenant-messages_en.properties`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/event/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/event/TenantCreatedEvent.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/port/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/port/TenantRoleValidationPort.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/Tenant.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/TenantMember.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/repository/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/repository/TenantRepository.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/repository/TenantMemberRepository.java`
- Test: `eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/domain/model/TenantDomainTest.java`

**Interfaces:**
- Consumes: `BaseAggregateRoot`, `TenantAuditableEntity`, `BaseEvent`, `ErrorCode`, `TenantIdValidator`
- Produces: `Tenant`, `TenantMember`, `TenantStatus`, `TenantMemberStatus`, `TenantErrorCode` (41001–41013), `TenantCreatedEvent` (`tenant::event`), `TenantRoleValidationPort` (`tenant::port`), `TenantRepository`, `TenantMemberRepository`

- [ ] **Step 1: Write failing domain unit tests in `TenantDomainTest.java`**
  - 覆盖 `Tenant.create` / `createDefault` / `updateInfo` / `suspend`（默认租户 `"0"` 抛 `DEFAULT_TENANT_PROTECTED`）/ `activate` / `assertAvailable`（`SUSPENDED` 抛 `TENANT_SUSPENDED`，过期抛 `TENANT_EXPIRED`，`DELETED` 抛 `TENANT_SUSPENDED`）。
  - 覆盖 `TenantMember.create` / `assignRoles`（超 10 个角色抛 `TENANT_MEMBER_LIMIT_EXCEEDED` 或角色上限错）/ `promoteToOwner` / `demoteOwner` / `enable` / `disable` / `touchLastActive` / `getRoleIds()` 不可变。
- [ ] **Step 2: Run test to verify failure**
  - Run: `./gradlew :eagle-services:eagle-system-service:test --tests "com.eagle.system.tenant.domain.model.TenantDomainTest"`
  - Expected: FAIL (`com.eagle.system.tenant` missing).
- [ ] **Step 3: Implement Flyway migration, `Role` update, and `tenant` domain layer**
  - 编写 `V202612080002__add_tenant_module_and_role_isolation.sql`（建 `sys_tenant`/`sys_tenant_member`/`sys_tenant_member_role`、种子 `"0"`、`sys_role` 加 `tenant_id` 与 `uk_role_tenant_code`、回填存量 `sys_user`/`sys_user_role` 至 `"0"`）。
  - `Role.java` 继承 `TenantAuditableEntity` 并更新 `@Table` 联合唯一与前导索引。
  - 实现 `tenant` 域包、枚举、i18n、`TenantCreatedEvent`、`TenantRoleValidationPort`、`Tenant`、`TenantMember` 及 Repository 接口（全部接口方法附中文 Javadoc）。
- [ ] **Step 4: Run tests, checkstyle & coverage**
  - Run: `./gradlew :eagle-services:eagle-system-service:checkstyleMain :eagle-services:eagle-system-service:test :eagle-services:eagle-system-service:jacocoTestCoverageVerification`
  - Expected: PASS.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-system-service
  git commit -m "feat(system): add tenant domain model, Flyway tables, and tenant-scoped sys_role"
  ```

---

### Task 2: `eagle-system-service` `tenant` 应用服务、OHS 查询接口与 REST API

**Files:**
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/query/package-info.java` (`@NamedInterface("query")`)
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/query/TenantMembershipQuery.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/query/TenantAuthorizationSnapshot.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/query/TenantOptionView.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/...` (`TenantApplicationService`, `TenantMemberApplicationService`, `TenantMembershipQueryImpl`, commands/views + `package-info.java`)
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/infrastructure/config/TenantDataInitializer.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/interfaces/...` (`TenantAdminController`, `MyTenantController`, `TenantMemberController`, `record` request/response DTOs + `package-info.java`)
- Modify: `eagle-services/eagle-system-service/src/test/java/com/eagle/system/ModulithArchitectureTest.java`
- Test: `TenantApplicationServiceTest.java`, `TenantMemberApplicationServiceTest.java`, `TenantMembershipQueryImplTest.java`, `TenantControllersWebTest.java`

**Interfaces:**
- Consumes: Task 1 types + `TenantContextHolder`, `TenantRuntime`, `EagleAuthorizationExpressions`
- Produces: `TenantMembershipQuery` (`tenant::query`), `/api/tenants/**`, `/api/tenants/mine`, `/api/tenant/members/**`

- [ ] **Step 1: Write failing service, query & WebMVC tests**
  - `TenantMembershipQueryImplTest`: 指定可用租户（活跃成员返回角色并刷新 `lastActiveAt`、禁用成员 403、非成员普通用户 403、平台超管放行、停用/过期租户 403）；未指定租户按 `lastActiveAt DESC` → `"0"` → `joinedAt ASC` 选租户，无可用成员返回 `Optional.empty()`。
  - `TenantMemberApplicationServiceTest`: `maxMembers` 配额拦截、至少保留 1 名活跃 Owner 保护、`TenantRoleValidationPort` 校验。
  - `TenantControllersWebTest`: `@eagleAuthz.isPlatformAdmin()` 拦截租户创建/停用、`/api/tenants/mine` 登录态可查、`/api/tenant/members` 按当前租户执行。
- [ ] **Step 2: Run tests to verify failure**
  - Run: `./gradlew :eagle-services:eagle-system-service:test --tests "com.eagle.system.tenant.*"`
  - Expected: FAIL.
- [ ] **Step 3: Implement query OHS, application services, initializer, controllers, and update `ModulithArchitectureTest`**
  - 实现上述类并保证所有 DTO 顶层为 `record`、`MyTenantController` 无冗余 `@PreAuthorize("isAuthenticated()")`。
- [ ] **Step 4: Run tests, Modulith verification, checkstyle & coverage**
  - Run: `./gradlew :eagle-services:eagle-system-service:checkstyleMain :eagle-services:eagle-system-service:test :eagle-services:eagle-system-service:jacocoTestCoverageVerification`
  - Expected: PASS.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-system-service
  git commit -m "feat(system): implement tenant application services, query OHS, and REST APIs"
  ```

---

### Task 3: `eagle-system-service` `userrole` 租户联动（角色种子、双写与 `/internal/authorization`）

**Files:**
- Modify: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/package-info.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/event/TenantRoleProvisioningListener.java`
- Create: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantRoleValidationAdapter.java`
- Modify: `RoleDataInitializer.java`, `AccountEventApplicationService.java`, `UserApplicationService.java`
- Modify: `AuthorizationResult.java`, `AuthorizationView.java`, `AuthorizationInternalController.java`, `AuthorizationQueryApplicationService.java`
- Test: `AuthorizationQueryTenantTest.java`, `TenantRoleProvisioningListenerTest.java`, `TenantRoleValidationAdapterTest.java`

**Interfaces:**
- Consumes: `TenantMembershipQuery` (`tenant::query`), `TenantCreatedEvent` (`tenant::event`), `TenantRoleValidationPort` (`tenant::port`)
- Produces: `GET /internal/authorization/{accountId}?tenantId=...`（`AuthorizationView` 含 `@JsonInclude(NON_NULL) @Nullable String tenantId`）

- [ ] **Step 1: Write failing tests**
  - `TenantRoleProvisioningListenerTest`: 新租户事件仅创建 `admin` 与 `user`（绝不创建 `super_admin`），且为 `ownerAccountId` 分配新租户 `admin` 角色。
  - `TenantRoleValidationAdapterTest`: 校验非默认租户禁止分配 `super_admin` 或其他租户角色 ID。
  - `AuthorizationQueryTenantTest`: `enabled=false` 保持原行为（`tenantId == null`）；`enabled=true` 支持指定租户、自动选租户、无租户空角色、默认租户 `super_admin` 跨租户并入 `"super_admin"` 角色、以及 `enabled=false` 时注册/分配角色双写 `"0"` 成员。
- [ ] **Step 2: Run tests to verify failure**
  - Run: `./gradlew :eagle-services:eagle-system-service:test --tests "*AuthorizationQueryTenantTest" --tests "*TenantRole*"`
  - Expected: FAIL.
- [ ] **Step 3: Implement Modulith wiring, listeners, dual-write, and `/internal/authorization` tenant resolution**
  - 注意 `userrole` 不直接依赖 `tenant.domain.model.enums.TenantErrorCode`，角色验证异常使用 `SystemErrorCode`（`ROLE_NOT_FOUND` / `ROLE_SYSTEM_PROTECTED`）。
- [ ] **Step 4: Run full `eagle-system-service` suite (`ModulithArchitectureTest`, `InternalApiContractTest`, etc.)**
  - Run: `./gradlew :eagle-services:eagle-system-service:checkstyleMain :eagle-services:eagle-system-service:test :eagle-services:eagle-system-service:jacocoTestCoverageVerification`
  - Expected: PASS.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-system-service
  git commit -m "feat(system): integrate userrole authorization, dual-write, and tenant role seeding"
  ```

---

### Task 4: `eagle-auth-service` 授权适配、JWT 签发、`refresh_token` 复核与会话/登录日志租户字段

**Files:**
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/domain/port/AuthorizationInfo.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/domain/port/AuthorizationPort.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/remote/dto/AuthorizationInfoDto.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/remote/SystemAuthorizationClient.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/RemoteAuthorizationAdapter.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/EagleUserDetailsServiceImpl.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/config/OAuth2TokenConfig.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/domain/port/OnlineUserInfo.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/security/TokenTrackingHandler.java`
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/security/AuthenticationEventListener.java`
- Modify: `eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/domain/port/OnlineUserSnapshot.java`
- Test: `JwtTokenCustomizerTenantTest.java`, `RemoteAuthorizationAdapterTenantTest.java`, extend `TokenTrackingHandlerTest.java`

**Interfaces:**
- Consumes: `SystemAuthorizationClient.findByAccountId(accountId, tenantId)`, `SecurityConstants.DETAILS_TENANT_ID`, `EagleUser.getTenantId()`, `LoginLogIntegrationEvent.setTenantId`
- Produces: `AuthorizationPort.findAuthorizationInfo(Long, @Nullable String)`, `EagleUserDetailsServiceImpl.loadUserByUsernameAndTenant(String, @Nullable String)`, JWT `tenant_id` claim + `OnlineUserInfo.tenantId`

- [ ] **Step 1: Write failing tests**
  - `RemoteAuthorizationAdapterTenantTest`: 403 `ForbiddenException` 直接传播不走缓存降级；按 `{accountId}:t:{tenantId}` 分租户缓存；404 清理对应 key。
  - `JwtTokenCustomizerTenantTest`: `enabled=false` 保持原样无 `tenant_id`；`enabled=true` 将 `tenant_id` 写入 `access_token` 与 `id_token`；`refresh_token` 读取上一版 `access_token` claims 中的 `tenant_id` 并调用 `loadUserByUsernameAndTenant` 重新校验。
  - `TokenTrackingHandlerTest`: `enabled=true` 时 `OnlineUserInfo.tenantId()` 填充 JWT 中的 `tenant_id`；`enabled=false` 时为 `null`（`InternalApiContractTest` 保持绿）。
- [ ] **Step 2: Run tests to verify failure**
  - Run: `./gradlew :eagle-services:eagle-auth-service:test --tests "*TenantTest" --tests "*TokenTrackingHandlerTest"`
  - Expected: FAIL.
- [ ] **Step 3: Implement auth adapters, `EagleUserDetailsServiceImpl`, `OAuth2TokenConfig`, `TokenTrackingHandler`, `AuthenticationEventListener`, and `OnlineUserSnapshot`**
- [ ] **Step 4: Run `eagle-auth-service` and `eagle-system-service` tests & contracts**
  - Run: `./gradlew :eagle-services:eagle-auth-service:checkstyleMain :eagle-services:eagle-auth-service:test :eagle-services:eagle-auth-service:jacocoTestCoverageVerification :eagle-services:eagle-system-service:test --tests "*InternalApiContractTest"`
  - Expected: PASS.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-auth-service eagle-services/eagle-system-service
  git commit -m "feat(auth): issue tenant_id JWT claims, re-verify on refresh, and tag sessions"
  ```

---

### Task 5: `eagle-auth-service` 自定义 `tenant_switch` 切换租户授权与客户端配置

**Files:**
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/domain/AuthErrorCode.java`
- Modify: `eagle-services/eagle-auth-service/src/main/resources/messages_zh_CN.properties` & `messages_en.properties`
- Create: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/security/TenantSwitchAuthenticationToken.java`
- Create: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/security/TenantSwitchAuthenticationConverter.java`
- Create: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/security/TenantSwitchAuthenticationProvider.java`
- Modify: `OAuth2AuthorizationServerSecurityConfig.java`, `CustomGrantPublicClientAuthenticationConverter.java`, `OAuthClientProperties.java`, `OAuthAppClientProperties.java`
- Test: `TenantSwitchAuthenticationConverterTest.java`, `TenantSwitchAuthenticationProviderTest.java`

**Interfaces:**
- Consumes: `BlacklistAwareJwtDecoder`, `EagleJwtAuthenticationConverter.requireUserToken`, `EagleUserDetailsServiceImpl.loadUserByUsernameAndTenant`, `OAuth2TokenGenerator`, `OAuth2AuthorizationService`
- Produces: `grant_type=tenant_switch`（`TenantSwitchAuthenticationToken.TENANT_SWITCH`）

- [ ] **Step 1: Write failing tests**
  - `TenantSwitchAuthenticationConverterTest`: 匹配 `grant_type=tenant_switch`、`tenant_id` 校验、`subject_token` 参数或 `Authorization: Bearer` 头提取（忽略 `Basic` 认证头）。
  - `TenantSwitchAuthenticationProviderTest`: `enabled=false` 拒绝；机器 token 拒绝；冻结/黑名单账号拒绝；无权访问目标租户返回 `access_denied`；成功切换签发含目标 `tenant_id` 与新角色列表的 `access_token`、`refresh_token`、`id_token`（且不触发登录失败/成功 `AuthenticationSuccessEvent` 统计）。
- [ ] **Step 2: Run tests to verify failure**
  - Run: `./gradlew :eagle-services:eagle-auth-service:test --tests "*TenantSwitch*"`
  - Expected: FAIL.
- [ ] **Step 3: Implement `AuthErrorCode` (11070–11073), i18n, `tenant_switch` Token/Converter/Provider, and client grant defaults**
  - 注意：`TenantSwitchAuthenticationProvider` 调用 `tokenGenerator` 时可通过 `OAuth2TokenContext` / 请求属性或临时 `TenantContextHolder` 让 `OAuth2TokenConfig` 准确获得 `targetTenantId`，同时保持与 `AbstractCustomGrantAuthenticationProvider` 一致的 `OAuth2Authorization` 持久化格式（Principal 为 `username` 字符串，兼容 SAS Jackson 白名单与 `refresh_token` / `/userinfo`）。
- [ ] **Step 4: Run `eagle-auth-service` tests, checkstyle & coverage**
  - Run: `./gradlew :eagle-services:eagle-auth-service:checkstyleMain :eagle-services:eagle-auth-service:test :eagle-services:eagle-auth-service:jacocoTestCoverageVerification`
  - Expected: PASS.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-auth-service
  git commit -m "feat(auth): add tenant_switch OAuth2 grant type for tenant switching"
  ```

---

### Task 6: 平台级权限收敛（`@eagleAuthz.isPlatformAdmin()`、`AuthWebSecurityConfig`）与 Phase 2 全仓验收

**Files:**
- Modify: `eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/config/AuthWebSecurityConfig.java`（挂载 `TenantContextFilter` 到 `BearerTokenAuthenticationFilter` 之后；`/actuator/**` 改用双模式 `AuthorizationManager`）
- Modify: `OAuthClientController.java`, `BlacklistController.java`, `AccountController.java`（112/127/139 行）
- Modify: `DictController.java`（写接口）、`MonitorController.java`（`listServices()`）、`UserController.java`（`PUT /{id}`）
- Test: `PlatformAdminSecurityTest.java`（`auth-service` 与 `system-service` 双模式 `MockMvc` / `@WebMvcTest` 验证 `enabled=false` 时 `ROLE_admin` 放行、`enabled=true` 时租户 `ROLE_admin` 403 且 `ROLE_super_admin` 放行）

**Interfaces:**
- Consumes: `EagleAuthorizationExpressions` (`@eagleAuthz.isPlatformAdmin()`), `TenantContextFilter`, `RoleHierarchy`
- Produces: 全仓平台级端点双模式安全边界

- [ ] **Step 1: Write failing dual-mode platform admin authorization tests**
- [ ] **Step 2: Run tests to verify failure**
  - Run: `./gradlew :eagle-services:eagle-auth-service:test --tests "*PlatformAdminSecurityTest" :eagle-services:eagle-system-service:test --tests "*PlatformAdminSecurityTest"`
  - Expected: FAIL.
- [ ] **Step 3: Implement `AuthWebSecurityConfig` wiring and `@PreAuthorize("@eagleAuthz.isPlatformAdmin()")` updates across platform controllers (and update any affected controller slice tests to import `EagleAuthorizationExpressions` if needed)**
- [ ] **Step 4: Run full-repo Phase 2 verification suite**
  - Run:
    ```bash
    ./gradlew checkstyleMain
    ./gradlew build jacocoTestCoverageVerification
    ```
  - Expected: PASS across all 4 services, 15 starters, and `eagle-bom`.
- [ ] **Step 5: Commit**
  ```bash
  git add eagle-services/eagle-auth-service eagle-services/eagle-system-service
  git commit -m "feat(security): enforce platform-admin authorization boundary across auth and system"
  ```
