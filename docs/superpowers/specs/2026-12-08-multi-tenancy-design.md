# Eagle Cloud 多租户架构设计文档

> **状态**：待最终审批（已通过独立构建者审阅并合入权限与边界确认）
> **日期**：2026-12-08
> **基线**：Spring Boot 4.2.0 / Spring Cloud 2026.0.0 / Spring Modulith 2.2.0 / Hibernate 7.4.x / Jackson 3 / Java 25（纯 Servlet + 虚拟线程）

---

## 1. 背景、目标与非目标

### 1.1 背景

Eagle Cloud 仓库在历史提交 `0dbd65e6` 曾移除零消费方的早期 `eagle-tenant-starter`（彼时采用 `@FilterDef/@Filter` + `@TenantFilter` 切面），并随后从 `sys_file`、`eagle_audit_log`、`auth_blacklist` 清理了残留的 `tenant_id` 字段。当前底座已完成向 Spring Boot 4.2、Hibernate 7.4、Java 25 纯 Servlet 虚拟线程、Namastack Outbox + RabbitMQ 以及 `eagle-monolith-service` 单体聚合运行模式的升级。

随着业务进入 SaaS / 多组织化演进阶段，需要在现代底座之上重新构建一套安全、完整、可开关的多租户体系。

### 1.2 已确认核心需求

1. **隔离模式**：共享库共享表（`tenant_id` 列级隔离）。
2. **账号与租户模型**：全局账号 + 多租户成员（同一 `Account` 可加入多个租户，并在不同租户内持有不同角色）。
3. **全局开关**：默认不启用（`eagle.tenant.enabled=false`），通过统一配置项控制多租户开关。
4. **数据字典归属**：`sys_dict` 与 `sys_dict_item` 保持平台全局共享。

> **关于总开关配置规范的说明**：仓库既有规范约定普通业务 Starter 不设 `eagle.xxx.enabled` 总开关，本次因用户显式要求"默认不启用，通过一个配置控制是否启用多租户"而破例保留 `eagle.tenant.enabled`（默认 `false`）。经核查 `AbstractLayeredArchitectureTest`，无总开关静态拦截冲突。

### 1.3 目标

- **关闭态零回归（`eagle.tenant.enabled=false`）**：认证流程、JWT Claims、REST API 行为、Cache Key、OSS ObjectKey、WebSocket 广播主题及现有离线单测保持 100% 向后兼容；数据库表携带默认租户 `"0"`，后续随时将开关切换为 `true` 时存量数据天然归属默认租户 `"0"`，**无需停机回填**。
- **开启态全链路隔离（`eagle.tenant.enabled=true`）**：覆盖 Gateway / Monolith 入口、OAuth2 认证签发与切换、Resource Server 上下文注入与防伪造校验、Hibernate 7 列级隔离、RestClient 内部调用透传、AMQP + Namastack Outbox 事件传播、Redis 缓存/锁/限流隔离、MinIO/本地存储路径隔离、WebSocket/STOMP 主题与私信隔离、AuditLog 与 Idempotency 隔离。
- **工程门禁全通过**：全面满足 NullAway（`@NullMarked`/`@Nullable`）、Checkstyle（接口中文 Javadoc、`record` DTO、实体禁 `@Data`/`@Builder`）、ArchUnit、`ModulithArchitectureTest` 与 JaCoCo（`*.domain.model` >= 60% 分支覆盖率）。

### 1.4 非目标与反目标

- **非目标**：
  - 不实现独立 Schema 或独立数据库（`DATABASE` / `SCHEMA` 模式）的多数据源路由，保留未来大客户独库扩展接口可能性即可。
  - 不引入任何 WebFlux / Reactor 响应式上下文或过滤器（仓库禁用 WebFlux）。
- **反目标（Absolute Anti-Goals）**：
  - 绝不允许已认证的普通用户通过伪造请求头 `X-Tenant-Id` 访问或写入其他租户数据。
  - 绝不允许在 `eagle.tenant.enabled=true` 时，因异步线程/MQ 消费者/定时任务漏设 `TenantContextHolder` 而静默读写默认租户 `"0"` 数据造成跨租户污染或泄漏。

---

## 2. 架构选型对比（Approaches）

### 2.1 数据隔离机制：Hibernate 7 原生 `@TenantId` vs 旧版 `@FilterDef/@Filter` AOP

| 维度 | 方案 A：Hibernate 7 `@TenantId` + `CurrentTenantIdentifierResolver`（选用） | 方案 B：旧版 `@FilterDef/@Filter` + `@TenantFilter` AOP 切面 |
| --- | --- | --- |
| 拦截范围 | 覆盖 JPQL、Criteria、派生查询、**`EntityManager.find` / `findById`**、UPDATE、DELETE | `findById` 默认不触发 Hibernate Filter，易产生主键穿透越权 |
| 自动写入 | 持久化时 Hibernate 自动填充 `@TenantId` 字段 | 需在每个实体手写 `@PrePersist` 回调 |
| 跨租户放行 | 支持 Hibernate 7 `isRoot(tenantId)` 原生判定，平台级运维天然支持 | 需绕过切面或手动关闭 Filter |
| 心智负担 | 只需实体继承租户基类，业务 Service 无需任何注解 | 每个 Service 方法都必须记得标注 `@TenantFilter`，漏标即裸奔 |

**选型结论**：采用 **方案 A（Hibernate 7 原生 `@TenantId`）**。

### 2.2 多租户内核落位：内置于 `eagle-common-starter` vs 新增独立 `eagle-tenant-starter`

- **选项 1（选用）**：在 `eagle-common-starter` 新增轻量内核包 `com.eagle.common.tenant`（配置属性、上下文持有者、校验器、异步线程装饰器扩展），各现有 Starter（`data-jpa`、`resource-server`、`restclient`、`amqp`、`redis`、`audit-log`、`idempotency`）直接原生感知该内核。
- **选项 2**：新建第 16 个 Starter `eagle-tenant-starter`。
- **选用原因**：上述 7 个 Starter 全部已经直接依赖 `eagle-common-starter`。将轻量内核置于 `eagle-common-starter` 可做到**零循环依赖、零反射/Optional 桥接黑魔法、零额外 BOM/依赖管理负担**，且全仓开启/关闭仅通过 `eagle.tenant.enabled` 控制，后续通过 `scaffoldService` 生成的新服务天然具备多租户能力。

### 2.3 租户与成员域归属 + 切换机制：`system-service` `tenant` 模块 + `tenant_switch` grant vs 下沉 `auth-service`

- **选项 1（选用）**：`eagle-system-service` 新增 Spring Modulith 模块 `com.eagle.system.tenant` 管理 `Tenant` 与 `TenantMember`；`eagle-auth-service` 保持纯粹全局身份认证（`auth_account` 不加 `tenant_id`），在 `OAuth2TokenConfig` 签发 Token 时及 `grant_type=tenant_switch` 时，通过既有的内部接口 `/internal/authorization/{accountId}` 从 `system-service` 拉取租户校验结果与该租户下角色。
- **选项 2**：将租户和成员表放在 `eagle-auth-service`。
- **选用原因**：角色与权限体系（`sys_role`）位于 `eagle-system-service`，将成员与成员角色关系保留在 `eagle-system-service` 可避免"成员归属"与"成员角色"跨服务/跨库分裂；同时 `auth-service` 登录签发流程本来就通过 [SystemAuthorizationClient.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/remote/SystemAuthorizationClient.java) 调用 `system-service`，复用该链路成本最低且完全符合 DDD 边界。

---

## 3. 配置模型与多租户内核（`eagle-common-starter`）

### 3.1 配置属性 `TenantProperties`

包路径：`com.eagle.common.tenant`，使用 `@ConfigurationProperties(prefix = "eagle.tenant")`：

| 属性名 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `enabled` | `boolean` | `false` | 全局多租户总开关。`false` 时退化为单租户兼容模式（共享数据归属 `"0"`） |
| `defaultTenantId` | `String` | `"0"` | 默认租户 ID；`enabled=false` 时固定使用该值，`enabled=true` 时作为系统初始内置租户 |
| `headerName` | `String` | `"X-Tenant-Id"` | HTTP 请求头 / AMQP 消息头名称 |
| `allowHeaderOverrideForSuperAdmin` | `boolean` | `true` | 是否允许平台超管（`ROLE_super_admin`）在 `enabled=true` 时通过请求头临时切入目标租户 |
| `globalCacheNames` | `Set<String>` | `{"dict", "sys:dict", "dict:type", "auth:blacklist"}` | 全局共享缓存名称白名单（开启多租户后仍不拼接租户前缀） |

### 3.2 格式校验 `TenantIdValidator`

- 合法格式正则：`^[a-zA-Z0-9_-]{1,64}$`。
- 目的：严禁空白字符、`/`、`..`、`:`、`*` 等特殊字符进入租户 ID，从源头杜绝 Redis Key 注入、OSS 对象路径穿越及日志注入风险。
- 内部保留哨兵值（`"__ROOT__"`、`"__UNBOUND__"`）由 `TenantIdValidator` 显式拒绝作为外部输入（注意它们虽符合字符集，但以 `__` 开头且保留，因此正则可进一步约定不允许外部传入以 `__` 开头，或直接显式禁止 `ROOT_TENANT_ID` / `UNBOUND_TENANT_ID`）。**设计决定**：`TenantIdValidator` 显式拒绝 `ROOT_TENANT_ID`、`UNBOUND_TENANT_ID` 及非 `^[a-zA-Z0-9_-]{1,64}$` 的任意字符串，校验失败抛出 `TenantContextErrorCode.TENANT_ID_INVALID`（HTTP 400）。

### 3.3 `TenantContextHolder` 与 `TenantRuntime`

- **保留常量**：
  - `ROOT_TENANT_ID = "__ROOT__"`：平台跨租户操作标识（对应 Hibernate `isRoot()`）。
  - `UNBOUND_TENANT_ID = "__UNBOUND__"`：在 `enabled=true` 且当前线程未绑定任何业务租户时使用的安全占位标识（fail-closed）。
  - `MDC_TENANT_ID = "tenantId"`：SLF4J MDC 字段名，供日志与链路追踪自动携带。
- **`TenantContextHolder`（`ThreadLocal<TenantContext>`）**：
  - `TenantContext` 不可变记录：`record TenantContext(@Nullable String tenantId, boolean ignoreTenant)`。
  - 核心静态 API：
    - `setTenantId(@Nullable String tenantId)`：校验非空格式后写入当前线程上下文并同步 `MDC.put(MDC_TENANT_ID, tenantId)`；传 `null` 等价于清除租户 ID（若 `ignoreTenant` 同为 `false` 则清掉 MDC）。
    - `@Nullable String getTenantId()`：返回当前业务租户 ID（`ignoreTenant=true` 或未绑定时返回 `null`）。
    - `boolean isIgnoreTenant()`：是否处于跨租户豁免态。
    - `void clear()`：移除 `ThreadLocal` 与 `MDC` 中的 `tenantId`。
    - `void runAsTenant(String tenantId, Runnable action)` / `<T> T runAsTenant(String tenantId, Supplier<T> action)`：保存旧上下文快照 → 设新租户（`ignoreTenant=false`） → 执行 → `finally` 还原旧快照。
    - `void runIgnoringTenant(Runnable action)` / `<T> T runIgnoringTenant(Supplier<T> action)`：保存旧上下文快照 → 设 `ignoreTenant=true` → 执行 → `finally` 还原旧快照。
- **`TenantRuntime`**：
  - 持有静态 `volatile TenantProperties` 引用，由 `EagleTenantAutoConfiguration` 在 Spring 启动时初始化。
  - 无 Spring 容器时默认等价于 `enabled=false, defaultTenantId="0", headerName="X-Tenant-Id"`，确保纯 JUnit 单元测试开箱可用；同时提供包级/测试辅助方法 `configureForTest(TenantProperties)` 与 `reset()`（用于并发/双模式单元测试，测试 `@AfterEach` 恢复）。

### 3.4 公共错误码 `TenantContextErrorCode`

放置于 `eagle-common-starter` (`com.eagle.common.tenant`)，使用独立号段 `17001–17099`（已核对全仓无冲突）：

| 枚举项 | 数字码 | i18n Key | 默认消息 | HTTP 语义 |
| --- | --- | --- | --- | --- |
| `TENANT_ID_INVALID` | `17001` | `error.tenant.id_invalid` | 租户标识格式非法 | 400 (`toDomainException`) |
| `TENANT_HEADER_MISMATCH` | `17002` | `error.tenant.header_mismatch` | 请求头与令牌租户上下文不一致 | 403 (`toForbiddenException`) |
| `TENANT_CONTEXT_MISSING` | `17003` | `error.tenant.context_missing` | 缺少有效的租户上下文 | 403 (`toForbiddenException`) |

需在 `eagle-common-starter`（及各服务）补充成对 `messages_zh_CN.properties` / `messages_en.properties`，确保 `AbstractLayeredArchitectureTest.i18nMessageFilesShouldHaveMatchingKeys` 通过。

### 3.5 异步与虚拟线程传播

扩展 [EagleContextPropagatingTaskDecorator.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/config/EagleContextPropagatingTaskDecorator.java)：
1. 在任务提交线程捕获 `TenantContextHolder.capture()` 快照（`tenantId` + `ignoreTenant`）。
2. 在工作线程执行前记录线程原有快照，应用提交线程快照并同步 MDC `tenantId`。
3. `finally` 块精确还原工作线程原有快照与 MDC，防止线程池/虚拟线程载体状态泄漏。
4. 若类路径存在 `io.micrometer:context-propagation`，同时通过 `EagleTenantAutoConfiguration` 注册 `ThreadLocalAccessor<TenantContext>`，覆盖 Micrometer `ContextSnapshotFactory` 驱动的所有异步场景。

---

## 4. 数据层隔离设计（`eagle-data-jpa-starter` + Flyway + 全表矩阵）

### 4.1 租户实体基类

在 `com.eagle.datajpa.base` 新增三个 `@MappedSuperclass` 基类，与现有 `BaseAggregateRoot<T>`、`AuditableEntity`、`BaseEntity` 并存：

1. **`TenantBaseAggregateRoot<T extends AbstractAggregateRoot<T>> extends BaseAggregateRoot<T>`**
   - 继承 ID、审计字段、乐观锁及 `registerEvent()` 能力，不暴露 public setter（符合 `AbstractLayeredArchitectureTest`）。
   - 新增字段：
     ```java
     @TenantId
     @Column(name = "tenant_id", nullable = false, updatable = false, length = 64, comment = "租户 ID")
     private String tenantId;
     ```
   - `@PrePersist` 守卫（`guardTenantOnPersist`）：
     - 若 `TenantRuntime.isEnabled()` 且（`tenantId == null` 或 `tenantId.isBlank()` 或 `TenantContextHolder.UNBOUND_TENANT_ID.equals(tenantId)` 或 `TenantContextHolder.ROOT_TENANT_ID.equals(tenantId)`）：立即抛出 `TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException()`。
     - 若 `!TenantRuntime.isEnabled()` 且 `tenantId == null`：兜底设为 `TenantRuntime.getDefaultTenantId()`（`"0"`）。
2. **`TenantAuditableEntity extends AuditableEntity`**
   - 为不需要领域事件容器的独立租户实体（如 `Role`、`FileMetadata`、`SysLog`、`DeadLetterRecord`、`UserAnnouncementCursor`）提供同等 `@TenantId` 字段与 `@PrePersist` 守卫。
3. **`TenantBaseEntity extends BaseEntity`**
   - 为聚合内部子实体提供同等 `@TenantId` 字段与 `@PrePersist` 守卫（如后续业务新增订单行等）。

> **为什么需要 `@PrePersist` 守卫？**
> 当 `enabled=true` 且调用方处于未绑定租户的后台线程时，`EagleTenantIdentifierResolver` 会返回 `"__UNBOUND__"`。若没有 `@PrePersist` 守卫，Hibernate `@TenantId` 会把 `"__UNBOUND__"` 真实写入数据库。加上守卫后，读取时自动返回空集（fail-closed），写入时直接报错阻断，彻底杜绝脏数据落库。

### 4.2 Hibernate 7 `CurrentTenantIdentifierResolver` 实现

新建 `EagleTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String>`：

```java
@Override
public String resolveCurrentTenantIdentifier() {
    if (!TenantRuntime.isEnabled()) {
        return TenantRuntime.getDefaultTenantId();
    }
    if (TenantContextHolder.isIgnoreTenant()) {
        return TenantContextHolder.ROOT_TENANT_ID;
    }
    String current = TenantContextHolder.getTenantId();
    return (current != null && !current.isBlank())
            ? current
            : TenantContextHolder.UNBOUND_TENANT_ID;
}

@Override
public boolean validateExistingCurrentSessions() {
    return true;
}

@Override
public boolean isRoot(String tenantId) {
    return TenantContextHolder.ROOT_TENANT_ID.equals(tenantId);
}
```

- **装配方式**：在 [JpaConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/config/JpaConfig.java) 中定义 `@Bean EagleTenantIdentifierResolver`（`@ConditionalOnMissingBean`），并在 `eagleHibernatePropertiesConfigurer` 中注入 `AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER`（仅当 `emfBean.getJpaPropertyMap()` 未显式覆写该键时）。
- **设计决定 — 为什么不直接抛异常而返回 `UNBOUND_TENANT_ID`**：Hibernate 在打开任何 Session / 事务（哪怕只查全局表如 `auth_account`、`sys_dict`、`sys_tenant`）时均会调用 `resolveCurrentTenantIdentifier()`。如果此时抛出异常，全局接口与登录前接口将全部崩溃。返回 `UNBOUND_TENANT_ID` 可让全局表正常读写，同时让未绑定租户对 `@TenantId` 表的误查天然返回空结果。
- **平台运维/系统级任务读取多租户表**：统一显式包裹在 `TenantContextHolder.runIgnoringTenant(...)` 中；由于 `isRoot("__ROOT__")` 返回 `true`，Hibernate 7 会自动跳过 `tenant_id = ?` 过滤条件。

### 4.3 全库表归属与唯一约束矩阵

基于现有 `auth` 和 `system` 的 Flyway 脚本，全部数据库表划分如下：

#### A. 平台全局表（不加 `tenant_id`）

| 所属服务 | 表名 | 说明 |
| --- | --- | --- |
| `auth` | `auth_account` | 全局认证账号（登录名、手机号、微信/Apple 绑定均全局唯一） |
| `auth` | `auth_blacklist` | 全局身份/IP 黑名单 |
| `auth` | `oauth2_client` | OAuth2 客户端注册表 |
| `system` | `sys_user` | 全局用户档案（1:1 关联 `account_id`，姓名/头像/邮箱跨租户共享） |
| `system` | `sys_user_role` | 单租户模式（`enabled=false`）历史用户角色映射表，保留零破坏 |
| `system` | `sys_account_lifecycle` | 账号注销生命周期锁表（全局防重放） |
| `system` | `sys_dict`、`sys_dict_item` | **平台全局共享数据字典**（已由用户确认） |
| `system` | `sys_dead_letter` | **平台全局死信表**（设计决定：死信包含全局账号事件与不可反序列化报文，无租户上下文时必须可靠落库；新增可空展示字段 `tenant_id varchar(64)` 供运维检索，但不启用 `@TenantId` 过滤与 fail-closed 拦截） |
| `system` | `sys_tenant` | **新增**：租户主表 |
| `system` | `sys_tenant_member` | **新增**：全局账号与租户成员关联表 |
| `system` | `sys_tenant_member_role` | **新增**：成员在特定租户内的角色关联表（无外键） |
| 共享基础设施 | `outbox_record`、`outbox_instance`、`outbox_partition`、`event_publication` | Namastack Outbox 与 Spring Modulith 事件持久化表 |

#### B. 租户隔离表（增加 `tenant_id varchar(64) not null default '0'` + `@TenantId`）

| 所属服务 | 表名 | 原全局唯一约束调整 | 新增/调整索引（`tenant_id` 前导） |
| --- | --- | --- | --- |
| `system` | `sys_role` | 删除 `role_code` 单列唯一，改为 **`uk_role_tenant_code (tenant_id, role_code)`** | `idx_role_tenant_type (tenant_id, role_type)`、`idx_role_tenant_status (tenant_id, status)` |
| `system` | `sys_file` | 保留 `uk_file_bucket_key (bucket, object_key)`（对象 Key 物理全局唯一） | `idx_file_tenant_uploaded_by (tenant_id, uploaded_by)` |
| `system` | `user_message` | 删除 `uk_user_message_biz_key`，改为 **`uk_user_message_tenant_biz_key (tenant_id, biz_key)`**（PostgreSQL 下多行 `biz_key IS NULL` 仍兼容） | `idx_user_message_tenant_user_unread (tenant_id, user_id, is_read)` |
| `system` | `announcement` | 无 | `idx_announcement_tenant_publish_expire (tenant_id, publish_time, expire_time)`、`idx_announcement_tenant_revoked (tenant_id, revoked)` |
| `system` | `user_announcement_cursor` | 删除 `uk_user_announcement_cursor_user`，改为 **`uk_user_announcement_cursor_tenant_user (tenant_id, user_id)`** | 联合唯一索引已覆盖 |
| `system` | `sys_log` | 保留 `uk_sys_log_event_id (event_id)`（MQ 幂等键全局唯一） | `idx_sys_log_tenant_create_time (tenant_id, create_time)`、`idx_sys_log_tenant_user (tenant_id, user_id)` |
| `auth` & `system`（共享表） | `eagle_audit_log` | 无 | `idx_audit_log_tenant (tenant_id, occurred_at)` |

> **设计决定 — `sys_log` 与无绑定事件的降级策略**：
> 1. `LoginLogIntegrationEvent` 扩展可选 `@Nullable String tenantId` 字段（`@JsonInclude(NON_NULL)`），同步更新 `docs/contracts/*.json`；成功登录时 `AuthenticationEventListener` 从 `EagleUser.getTenantId()` 写入该值。
> 2. 对于**登录失败**（`AuthenticationFailureBadCredentialsEvent` 尚未解析租户）、匿名请求审计或无租户新用户登录日志，消费端 `SystemLogApplicationService.recordLogin(...)` 若检测到当前无有效 `tenantId`，显式以 `TenantContextHolder.runAsTenant(TenantRuntime.getDefaultTenantId(), ...)` 归入平台默认租户 `"0"` 落库，避免触发 `@PrePersist` 失败引发 MQ 重试雪崩与 DLQ 积压。
> 3. `DeadLetterRecord` 保持继承 `AuditableEntity`（不做 `@TenantId` 强隔离），新增 `@Nullable String tenantId` 元数据字段记录来源租户（如有），确保畸形报文与全局事件死信 100% 落库留证。

> **Flyway 迁移规范与单体幂等处理**：
> 1. `eagle_audit_log` 同时存在于 `auth` 和 `system` 两服务的 Flyway 基线中。两服务各自新增迁移脚本对 `eagle_audit_log` 执行 `ALTER TABLE eagle_audit_log ADD COLUMN IF NOT EXISTS tenant_id varchar(64) not null default '0'` 与 `CREATE INDEX IF NOT EXISTS idx_audit_log_tenant on eagle_audit_log (tenant_id, occurred_at)`，同时更新 [IdempotentSharedTableResourceProvider.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/flyway/IdempotentSharedTableResourceProvider.java) 中 `CREATE_AUDIT_INDEX` 正则补充 `idx_audit_log_tenant`，确保 `eagle-monolith-service` 单库重复执行完全幂等。
> 2. 经排查，目前 `eagle-system-service` 唯一的 JDBC 原生访问 [JdbcAccountLifecycleAdapter.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/persistence/JdbcAccountLifecycleAdapter.java) 操作的是全局表 `sys_account_lifecycle`，无需加 `tenant_id`。后续任何涉及租户隔离表的 `@Query(nativeQuery = true)` 或 `JdbcClient`/`JdbcTemplate` 必须显式在 `WHERE` 条件中绑定 `:tenantId`。

---

## 5. 租户领域模型与 Spring Modulith 设计（`eagle-system-service`）

### 5.1 Spring Modulith 模块边界

在 `eagle-system-service` 新增第 9 个业务模块 `com.eagle.system.tenant`：

- **`com.eagle.system.tenant`**：
  - `@ApplicationModule(displayName = "租户管理模块", allowedDependencies = {})`
  - 对外暴露 `@NamedInterface("query")`：
    - `TenantMembershipQuery`（查询与校验账号在指定/自动挑选租户下的有效性与租户内角色 ID 列表、查询活跃租户列表供定时任务使用、提供平台管理员判定入口或基于 `TenantMember` 角色分配更新）。
  - 对外暴露 `@NamedInterface("event")`：
    - `TenantCreatedEvent(String tenantId, @Nullable Long ownerAccountId)`：租户创建成功事件（同服务内 Spring 领域事件）。
- **`com.eagle.system.userrole`**：
  - `allowedDependencies = {"base::dead-letter", "log::query", "tenant::query", "tenant::event"}`
  - 通过 `tenant::query` 在授权查询与角色赋值时联动，通过监听 `tenant::event`（`TenantCreatedEvent`）在新租户创建时于 `TenantContextHolder.runAsTenant(event.tenantId(), ...)` 中自动预置该租户默认角色（`admin`、`user`），**依赖方向严格为 `userrole -> tenant`，绝无循环依赖**。
- **跨模块校验**：新增 `operations` 等模块如需要租户信息，仅通过 `tenant::query` 访问；其余现有模块保持 `allowedDependencies` 不变。

### 5.2 领域聚合根与核心不变性

#### 5.2.1 `Tenant` 聚合根（`sys_tenant`，继承 `BaseAggregateRoot<Tenant>`）

- **字段**：
  - `tenantId` (`String`, `length = 64`, `unique = true`, `nullable = false`, `updatable = false`)：租户业务编码，创建时由 `TenantIdValidator` 校验。
  - `name` (`String`, `length = 128`, `nullable = false`)：租户名称。
  - `status` (`TenantStatus`: `ACTIVE`, `SUSPENDED`, `DELETED`)：`@Enumerated(EnumType.STRING)`。
  - `domain` (`@Nullable String`, `length = 128`, `unique = true`)：可选自定义域名，供后续扩展或网关识别。
  - `contactName` (`@Nullable String`, `length = 64`)、`contactPhone` (`@Nullable String`, `length = 20`)。
  - `expireTime` (`@Nullable LocalDateTime`)：到期时间，`null` 表示永久有效。
  - `maxMembers` (`@Nullable Integer`)：最大成员配额，`null` 表示不限制。
- **业务方法与不变性**：
  - `create(String tenantId, String name, @Nullable String domain, @Nullable String contactName, @Nullable String contactPhone, @Nullable LocalDateTime expireTime, @Nullable Integer maxMembers, @Nullable Long ownerAccountId)`：校验编码合法，初始化 `ACTIVE`，注册 `TenantCreatedEvent`。
  - `updateInfo(...)`：修改名称/联系人/域名/过期时间/配额；若已 `DELETED` 不可修改。
  - `suspend()`：停用租户；**默认租户 `"0"` 禁止停用或删除**（抛 `DEFAULT_TENANT_PROTECTED`）。
  - `activate()`：恢复为 `ACTIVE`。
  - `assertAvailable(LocalDateTime now)`：校验 `status == ACTIVE`（否则抛 `TENANT_SUSPENDED`）且 `expireTime == null || expireTime.isAfter(now)`（否则抛 `TENANT_EXPIRED`）。

#### 5.2.2 `TenantMember` 聚合根（`sys_tenant_member`，继承 `BaseAggregateRoot<TenantMember>`）

- **表与约束**：`sys_tenant_member`，联合唯一约束 `uk_tenant_member (tenant_id, account_id)`，索引 `idx_tenant_member_account (account_id)`。
- **字段**：
  - `tenantId` (`String`, `length = 64`, `nullable = false`, `updatable = false`)
  - `accountId` (`Long`, `nullable = false`, `updatable = false`)
  - `status` (`TenantMemberStatus`: `ACTIVE`, `DISABLED`)：`@Enumerated(EnumType.STRING)`
  - `owner` (`boolean`, `nullable = false`)：是否为租户拥有者
  - `joinedAt` (`LocalDateTime`, `nullable = false`)
  - `lastActiveAt` (`@Nullable LocalDateTime`)：最近一次登录或切换到该租户的时间
  - `roleIds` (`Set<Long>`)：`@ElementCollection(fetch = FetchType.LAZY)` 映射至 `sys_tenant_member_role (member_id, role_id)`，声明 `foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)`，保持与 `User.roleIds` 相同的最多 10 个角色上限。
- **业务不变性**：
  - 同一租户内 `accountId` 唯一；成员添加前由应用服务校验目标租户 `maxMembers` 配额及全局 `Account` / `User` 存在性。
  - 同一租户至少保留 1 名 `status == ACTIVE && owner == true` 的成员；移除成员或降级/禁用最后一名 Owner 均抛出 `TENANT_LAST_OWNER_PROTECTED`。
  - `assignRoles(Set<Long> roleIds)`：复用原有角色上限 `<= 10` 不变性，且应用服务校验传入 `roleIds` 全部属于当前 `tenantId`（防跨租户绑角色）。

### 5.3 模块错误码与接口契约

在 `com.eagle.system.tenant.domain.model.enums` 定义 `TenantErrorCode`（号段 `41001–41099`，已查全仓无冲突）：
- `41001 TENANT_NOT_FOUND`（404）
- `41002 TENANT_ALREADY_EXISTS`（409）
- `41003 TENANT_DOMAIN_EXISTS`（409）
- `41004 TENANT_SUSPENDED`（403）
- `41005 TENANT_EXPIRED`（403）
- `41006 DEFAULT_TENANT_PROTECTED`（400）
- `41007 TENANT_MEMBER_NOT_FOUND`（404）
- `41008 TENANT_MEMBER_ALREADY_EXISTS`（409）
- `41009 TENANT_MEMBER_DISABLED`（403）
- `41010 TENANT_LAST_OWNER_PROTECTED`（400）
- `41011 TENANT_MEMBER_LIMIT_EXCEEDED`（400）
- `41012 TENANT_ACCESS_DENIED`（403）
- `41013 TENANT_ROLE_SCOPE_MISMATCH`（400，所分配角色不属于目标租户）

**REST API 端点**（所有顶层 Request/Response DTO 一律使用 Java `record`）：

1. **平台租户管理接口**（`@PreAuthorize("hasRole('super_admin')")`）：
   - `POST /api/tenants`：创建租户（可指定 `ownerAccountId`，若指定则自动加为该租户 Owner 并绑定该租户新生成的 `admin` 角色）。
   - `GET /api/tenants`：分页查询所有租户。
   - `GET /api/tenants/{tenantId}`：查看租户详情。
   - `PUT /api/tenants/{tenantId}`：更新租户信息、配额与有效期。
   - `POST /api/tenants/{tenantId}/suspend`：停用租户。
   - `POST /api/tenants/{tenantId}/activate`：启用租户。
2. **当前用户租户列表接口**（任意已登录账号可访问，无权限表达式要求，且不依赖当前绑定租户）：
   - `GET /api/tenants/mine`：返回当前登录账号已加入且状态正常的租户列表（含 `tenantId`、`name`、`owner`、`lastActiveAt`、`current`），供前端登录选租户和右上角租户切换器展示。
   - **设计决定**：个人租户切换器只读全局表 `sys_tenant` + `sys_tenant_member`，因此即使用户拿到的是尚未绑定租户的基础 Token（`tenant_id = null`），也可正常调用 `/api/tenants/mine`（以及接收邀请或创建个人工作区等后续扩展）。
3. **租户内成员管理接口**（`@PreAuthorize("hasAnyRole('admin','super_admin')")`，作用于 `TenantContextHolder.getTenantId()` 当前租户）：
   - `GET /api/tenant/members`：分页查询当前租户下的成员及角色列表（Join 聚合全局 `sys_user` 的姓名/用户名/头像）。
   - `POST /api/tenant/members`：将已有全局 `Account`（按 `accountId` 或 `username`）加入当前租户并指定角色。
   - `PUT /api/tenant/members/{accountId}/roles`：调整成员在当前租户内的角色（及是否 Owner）。
   - `DELETE /api/tenant/members/{accountId}`：将成员移出当前租户（禁止移除最后一名 Owner）。

### 5.4 启动初始化与新租户角色初始化

- **`TenantDataInitializer` & 存量成员幂等回填**：
  - 幂等创建 `tenant_id = defaultTenantId ("0")`、名称 `"默认租户"`、`status = ACTIVE` 的 `Tenant` 记录（无论 `enabled` 是 `true` 还是 `false`，均确保 `"0"` 租户主数据就绪）。
  - **设计决定 — 兼容 `enabled=false` → `true` 零停机切换的双写/幂等回填机制**：
    1. **Flyway 幂等迁移回填**：新增表 `sys_tenant_member`、`sys_tenant_member_role` 时，由 Flyway 脚本一次性把存量 `sys_user`（及 `sys_user_role`）自动幂等回填为默认租户 `"0"` 的 `ACTIVE` 成员与对应角色。
    2. **关闭态双写默认租户成员**：当 `eagle.tenant.enabled=false` 运行期间，新账号注册消费（`AccountEventApplicationService.onAccountRegistered`）与角色分配（`UserApplicationService.assignRoles`）在写入 `sys_user` / `sys_user_role` 时，同步为默认租户 `"0"` 幂等维护对应的 `sys_tenant_member` / `sys_tenant_member_role`（若账号注销删除则同步移除）。这样无论何时将配置从 `false` 切到 `true`，所有既有与新增用户都已完整具备 `"0"` 租户成员身份与角色，**真正做到配置一改即生效、零锁死、零停机回填**。
- **`RoleDataInitializer`**：
  - 将系统角色种子初始化包裹在 `TenantContextHolder.runAsTenant(defaultTenantId, ...)` 中执行：为默认租户 `"0"` 幂等创建 `super_admin`、`admin`、`user` 三种系统角色。
  - 当默认管理员账号存在时：除沿用原有 `sys_user` + `sys_user_role` 维护外，同步在 `sys_tenant_member` 为默认租户 `"0"` 幂等确保其为 `ACTIVE` + `owner = true` 成员并持有 `"0"` 租户的 `super_admin`、`admin` 角色。
- **新租户自动初始化默认角色**：
  - 当通过管理接口新建业务租户（如 `t_acme`）并发布 `TenantCreatedEvent` 时，`userrole` 模块监听该事件（同事务同步监听 `ApplicationEvent`），在 `TenantContextHolder.runAsTenant(event.tenantId(), ...)` 中为该租户幂等创建 `admin`（租户管理员，`DataScope.ALL`）与 `user`（普通成员，`DataScope.SELF`）两个租户角色。
  - **关键安全约束**：`super_admin` 角色**仅存在于平台默认租户 `"0"`**，普通业务租户不预置 `super_admin` 角色，且普通租户成员管理接口禁止分配 `super_admin`。

---

## 6. 全局账号登录、JWT 签发与租户切换（`eagle-auth-service` + `eagle-resource-server-starter`）

### 6.1 常量与 `EagleUser` 扩展

- [SecurityConstants.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/constant/SecurityConstants.java) 新增：
  - `public static final String DETAILS_TENANT_ID = "tenant_id";`
- [EagleUser.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/dto/EagleUser.java) 新增：
  - `private final @Nullable String tenantId;`
  - 保留既有 7 参 / 11 参构造器（委托到新全参构造器，默认 `tenantId = null`），并新增带 `@Nullable String tenantId` 的构造器重载，保证已有调用方与测试零修改通过。

### 6.2 授权查询内部契约演进（`/internal/authorization/{accountId}`）

- **接口签名**：
  - `AuthorizationInternalController`：`GET /internal/authorization/{accountId}?tenantId={optionalTenantId}`（`@RequestParam(required = false) @Nullable String tenantId`）。
  - `SystemAuthorizationClient`：`@GetExchange("/{accountId}") AuthorizationInfoDto findByAccountId(@PathVariable Long accountId, @RequestParam(value = "tenantId", required = false) @Nullable String tenantId);`
- **DTO 扩展（向后兼容）**：
  - `AuthorizationView` / `AuthorizationInfoDto` / `AuthorizationInfo` 新增 `@Nullable String tenantId`（`AuthorizationInfo` 保留 3 参兼容重载；`AuthorizationInfoDto` 已标注 `@JsonIgnoreProperties(ignoreUnknown = true)`）。
- **查询逻辑分支（`AuthorizationQueryApplicationService`）**：
  - **当 `!TenantRuntime.isEnabled()`（默认关闭）**：完全走现有 `sys_user` + `sys_user_role` 逻辑，返回 `tenantId = null`。
  - **当 `TenantRuntime.isEnabled()`**：
    1. 读取全局 `sys_user` 的 `name` / `avatar`（若无用户档案则按原 404 语义处理，供引导管理员或未同步用户场景兜底）。
    2. 判定账号是否拥有默认租户 `"0"` 中的平台级 `super_admin` 角色（记为 `isPlatformSuperAdmin`）。
    3. **情况 A：请求显式指定 `targetTenantId`**：
       - 校验 `TenantIdValidator` 格式合法。
       - 校验目标租户存在且 `isAvailable()`（非停用、非过期）。
       - 查询账号在该租户的 `TenantMember`：
         - 若为 `ACTIVE` 成员：获取该成员在 `targetTenantId` 下的活跃角色码；若 `isPlatformSuperAdmin` 为真，并入 `super_admin` 角色码；更新 `lastActiveAt`。
         - 若非成员但 `isPlatformSuperAdmin` 为真：允许以 `super_admin` 身份进入该租户（**设计决定**：仅平台超管可免成员关系切入任意可用租户执行故障排查）。
         - 若既非 `ACTIVE` 成员又非平台超管（含成员被 `DISABLED`）：抛出 `TENANT_ACCESS_DENIED` / `TENANT_MEMBER_DISABLED`（HTTP 403，客户端在 `auth-service` 侧准确识别并转换为 `OAuth2AuthenticationException`）。
    4. **情况 B：请求未指定 `targetTenantId`（直接登录）**：
       - 查询该账号名下所有 `status == ACTIVE` 且所属租户 `isAvailable()` 的成员记录，按 `lastActiveAt DESC NULLS LAST`、优先默认租户 `"0"`、其次 `joinedAt ASC` 排序选出默认落点租户。
       - 若找到：返回选定 `tenantId` 及其在对应租户下的角色码（并按需并入 `super_admin`）。
       - 若账号尚未加入任何可用租户（如刚自助注册尚未被邀请进企业）：返回 `tenantId = null`、`roleCodes = Set.of()`（允许颁发"未绑定租户基础令牌"，供用户登录后查询 `/api/tenants/mine`、接收邀请或创建租户，此时受 `@TenantId` 保护的业务接口因其令牌无 `tenant_id` 而被阻断）。

> **重要设计细节 — 跨租户加载角色**：在 `system-service` 中查询 `targetTenantId` 下的 `Role` 时，`Role` 实体自身带有 `@TenantId`。因此 `AuthorizationQueryApplicationService` 必须在调用 `roleRepository.findAllById(roleIds)` 时显式包裹在 `TenantContextHolder.runAsTenant(resolvedTenantId, ...)` 中，确保严格只命中目标租户的有效角色。

### 6.3 登录与 JWT / Refresh Token 签发流程

1. **首次登录指定租户传递方式**：
   - 登录请求（表单登录 `/login`、短信/微信/Apple 自定义 grant、授权码流程 `/oauth2/token`）均可在请求头 `X-Tenant-Id` 或请求参数 `tenant_id` 携带目标租户 ID（请求参数优先于请求头，需通过 `TenantIdValidator`）。
   - `EagleUserDetailsServiceImpl` 在当前 Servlet 请求上下文中读取可选的 `targetTenantId`，连同 `accountId` 传入 `AuthorizationPort.findAuthorizationInfo(accountId, targetTenantId)`，将最终落定的 `tenantId` 与对应角色写入 `EagleUser`。
   - **设计决定（表单/Authorization Code 会话态延续）**：Spring Authorization Server 授权码模式下，用户先在 `/login` 登录，再重定向到 `/oauth2/authorize` 与 `/oauth2/token`；`OAuth2Authorization` 持久化中的 Principal 仅为 `username` 字符串。因此 `OAuth2TokenConfig.jwtTokenCustomizer` 在二次加载 `userDetailsService.loadUserByUsername(principal.getName())` 时：
     - **Refresh Token 续期**：优先从 `context.getAuthorization()` 读取上一版 Access Token 的 metadata（`OAuth2Authorization.Token.CLAIMS_METADATA_NAME -> "tenant_id"`）作为 `targetTenantId`（注意是纯 `String`，无需改动 SAS Jackson 多态白名单），重新调用 `AuthorizationPort` 校验成员资格与租户状态。若租户已被停用或成员被移除，refresh 立即失败并吊销后续访问能力。
     - **Authorization Code 首次兑换**：在登录或 `/oauth2/authorize` 阶段将用户选定的 `targetTenantId` 写入 `OAuth2Authorization` attribute（或在 `/oauth2/token` 请求携带 `tenant_id` 参数），不依赖无状态请求上的 `HttpSession`；若未指定则回落至 `AuthorizationPort(..., null)` 自动挑选最近活跃/默认租户。
2. **JWT Claim 写入（`OAuth2TokenConfig.jwtTokenCustomizer`）**：
   - 仅当 `TenantRuntime.isEnabled()` 时写入 `tenant_id` claim（若 `user.getTenantId() != null` 写入对应字符串；若为无租户基础 Token 则不写或写 `null` 并由转换器判空）。
   - 同时写入 `access_token` 和 `id_token`，使得 OIDC `/userinfo` 端点自动同步返回 `tenant_id`。
   - 当 `TenantRuntime.isEnabled() == false` 时，JWT Claims 与原版保持逐字段完全一致。

### 6.4 自定义 `tenant_switch` 切换租户授权流程

新增独立 OAuth2 Grant Type：`AuthorizationGrantType("tenant_switch")`。

- **新增组件**（位于 `com.eagle.auth.core.infrastructure.security`）：
  - `TenantSwitchAuthenticationToken`
  - `TenantSwitchAuthenticationConverter`
  - `TenantSwitchAuthenticationProvider`（继承或对齐 `AbstractCustomGrantAuthenticationProvider` 骨架，在 `OAuth2AuthorizationServerSecurityConfig.registerCustomGrants` 注册）
- **接口约定**：
  - `POST /oauth2/token`
  - 认证方式：已注册的 OAuth2 Client（在 `OAuthClientInitializer` 及 Flyway 迁移脚本中为合法前端/App Client 补充 `tenant_switch` 授权类型；`MachineClient` 机机客户端禁止该授权类型）。
  - 请求参数：`grant_type=tenant_switch`、`tenant_id=<targetTenantId>`；身份凭证优先取请求参数 `subject_token`，其次取 `Authorization: Bearer <access_token>`（需满足 `Authorization` 头不是用于 Client Basic 认证的 `Basic ...`）。
- **执行与校验步骤**：
  1. 检查 `TenantRuntime.isEnabled()`：若为 `false`，直接拒绝并抛出 `OAuth2AuthenticationException`（`AuthErrorCode.TENANT_SWITCH_DISABLED`）。
  2. 校验 `tenant_id` 参数非空且通过 `TenantIdValidator`（否则 `TENANT_ID_REQUIRED` / `TENANT_ID_INVALID`）。
  3. 使用 `BlacklistAwareJwtDecoder` 解码当前用户 Token，并调用 `EagleJwtAuthenticationConverter.requireUserToken(jwt)` 拒绝 `service` 机器令牌与已撤销/黑名单令牌。
  4. 提取 `accountId` / `username`，加载 `Account` 并检查未冻结及黑名单。
  5. 调用 `AuthorizationPort.findAuthorizationInfo(accountId, targetTenantId)` 校验目标租户可用性与成员资格，并拉取目标租户角色。
  6. 签发绑定新 `tenant_id` 与新 `roles` 的 `access_token`、`refresh_token`、`id_token`，保存 `OAuth2Authorization`，触发 `TokenTrackingHandler` 记录在线会话（不记录为密码登录失败/成功统计），返回标准 OAuth2 Token JSON 响应。
- **是否作废旧租户 Token？（设计决定）**：切换租户不强制吊销旧 Token（避免多标签页操作同一账号或移动端切换时瞬间互相踢下线，用户仍可主动调用 `/oauth2/revoke` 注销），仅签发带新 `tenant_id` 的新令牌；每个请求严格按自身携带 JWT 的 `tenant_id` 隔离执行。
- **`AuthErrorCode` 扩展**（号段 `11070–11079`）：
  - `11070 TENANT_SWITCH_DISABLED`
  - `11071 TENANT_ID_REQUIRED`
  - `11072 TENANT_ACCESS_DENIED`
  - `11073 TENANT_NOT_AVAILABLE`

---

## 7. 全链路安全边界、跨服务透传与中间件隔离

### 7.1 网关与单体入口（`eagle-gateway-service` + `eagle-monolith-service`）

1. **格式预检与伪造防御**：
   - 在 `eagle-gateway-service`（扩展 [RequestEnrichmentFilter.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-gateway-service/src/main/java/com/eagle/gateway/filter/RequestEnrichmentFilter.java) 或新增同顺序级过滤器 `TenantHeaderValidationFilter`，`order = HIGHEST_PRECEDENCE + 6`）与 `eagle-monolith-service`（`MonolithWebAutoConfiguration`）同时校验入站 `X-Tenant-Id` Header：若非空但不满足 `TenantIdValidator`，直接拦截返回 HTTP 400。
   - **安全边界**：Gateway 与 Monolith 入口仅做格式校验，**绝不从网关向内部伪造补充“已认证租户”**；下游资源服务器始终以 JWT `tenant_id` Claim 为唯一信任根。
2. **网关限流维度增强（[GatewayRateLimitFilter.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-gateway-service/src/main/java/com/eagle/gateway/filter/GatewayRateLimitFilter.java)）**：
   - 当 `TenantRuntime.isEnabled()` 且请求携带 JWT `tenant_id` claim（从 JWT payload 轻量提取，与当前 `extractJwtSubject` 同方式）时，在 `USER` / `API_KEY` / `IP` 限流 Key 中拼入 `t:{tenantId}:` 维度，防止单一租户流量打满打挂其他租户限流桶。

### 7.2 Resource Server 过滤与上下文绑定（`eagle-resource-server-starter`）

1. **`EagleJwtAuthenticationConverter`**：
   - 从 JWT 读取 `String tenantId = jwt.getClaim(SecurityConstants.DETAILS_TENANT_ID);`（仅当 `TenantRuntime.isEnabled()` 且非空时校验格式后注入 `EagleUser`）。
2. **新增 `TenantContextFilter`（`OncePerRequestFilter`）**：
   - **挂载位置**：在 Spring Security FilterChain 内部通过 `http.addFilterAfter(tenantContextFilter, BearerTokenAuthenticationFilter.class)` 挂载（同时覆盖 [ResourceServerSecurityConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/ResourceServerSecurityConfig.java) 的用户链、[SystemSecurityConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-system-service/src/main/java/com/eagle/system/base/infrastructure/config/SystemSecurityConfig.java) 的内部链、[AuthInternalSecurityConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/config/AuthInternalSecurityConfig.java) 与 [AuthWebSecurityConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/config/AuthWebSecurityConfig.java)）。
   - **关键原因**：不能依赖普通 Servlet Filter，因为只有在 `BearerTokenAuthenticationFilter` 之后执行，才能拿到已验签的 `SecurityContext`！
   - **执行逻辑**：
     ```
     try {
       if (!TenantRuntime.isEnabled()) {
         chain.doFilter(req, res); return;
       }
       Authentication auth = SecurityContextHolder.getContext().getAuthentication();
       String headerTenant = normalizeAndValidate(req.getHeader(headerName)); // 非法格式抛 400
       if (auth instanceof EagleAuthentication eagleAuth) {
         EagleUser user = (EagleUser) eagleAuth.getPrincipal();
         String jwtTenant = user.getTenantId();
         if (headerTenant != null && !headerTenant.equals(jwtTenant)) {
           if (allowHeaderOverrideForSuperAdmin && hasRole(auth, "super_admin")) {
             TenantContextHolder.setTenantId(headerTenant);
           } else {
             writeForbidden(res, TENANT_HEADER_MISMATCH); return;
           }
         } else if (jwtTenant != null) {
           TenantContextHolder.setTenantId(jwtTenant);
         }
         // 注：若 jwtTenant == null（未加入任何租户的新账号），TenantContextHolder 保持未绑定态
       } else if (isServiceToken(auth)) {
         // /internal/** 内部机机调用，可信采纳调用方透传的 X-Tenant-Id Header
         if (headerTenant != null) {
           TenantContextHolder.setTenantId(headerTenant);
         }
       }
       // 匿名请求不写入 TenantContextHolder，维持 UNBOUND 安全语义
       chain.doFilter(req, res);
     } finally {
       TenantContextHolder.clear();
     }
     ```
   - **`monolith` 单体进程内调用兼容**：单体模式下 `InProcessClientHttpRequestFactory` 直调本进程 `DispatcherServlet`，此时若请求走 `/internal/**`，[MonolithInternalPathBlockingFilter](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/monolith/MonolithInternalPathBlockingFilter.java) 仅拦截外部路径、放行进程内调度，且内部调用经 `RestClient` 带入 `X-Tenant-Id`；`TenantContextFilter` 在单体进程内 `try/finally` 前先备份并最终还原调用前 `TenantContextHolder` 快照（使用 `runAsTenant` 或保存 `previous` 快照），**避免进程内嵌套 HTTP 调用把外层请求的 `TenantContextHolder` 清空！**（这是单体模式极易踩坑的关键细节）。

### 7.3 跨服务同步 HTTP 透传（`eagle-restclient-starter`）

改造 [PropagatingHeadersClientHttpRequestInterceptor.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-restclient-starter/src/main/java/com/eagle/http/client/interceptor/PropagatingHeadersClientHttpRequestInterceptor.java)：
- 当 `TenantRuntime.isEnabled()` 为真时：
  - 若 `TenantContextHolder.getTenantId()` 存在有效真实租户（非 `null`、非 `ROOT`、非 `UNBOUND`），主动写入/覆盖 `request.getHeaders().set(headerName, tenantId)`。
  - 若当前处于 `ignoreTenant`（`ROOT`）或 `UNBOUND`，则**移除出站请求中可能从入站继承的 `X-Tenant-Id` 头**，防止后台线程或平台查询误把上一个请求的 Header 透传给下游。
- **优势**：即使是在 `@Async`、RabbitMQ 消费者、XXL-JOB 定时任务等没有 `HttpServletRequest` 的线程里发起的 `RestClient` 内部调用，也能 100% 透传当前租户上下文。

### 7.4 跨服务异步事件与 Outbox（`eagle-common-starter` + `eagle-amqp-starter` + `eagle-outbox-starter`）

1. **`BaseEvent`（[BaseEvent.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/event/BaseEvent.java)）**：
   - 新增字段：
     ```java
     @JsonInclude(JsonInclude.Include.NON_NULL)
     private @Nullable String tenantId;
     ```
   - 在 `protected BaseEvent()` 构造器中：若 `TenantRuntime.isEnabled()` 且 `TenantContextHolder.getTenantId()` 非空，自动填入 `this.tenantId`。
   - **契约兼容性**：`enabled=false` 时 `tenantId` 恒为 `null`，加之 `@JsonInclude(NON_NULL)`，序列化 JSON 与既有 `docs/contracts/*.json` 完全一致，零破坏性变更。
   - 领域事件与集成事件在 Outbox 表（`outbox_record`）序列化为 JSON 存储时，天然携带 `tenantId`，即使进程重启后由 Namastack Outbox 后台线程重放投递，事件载荷及消费端均能完整还原原租户。
2. **发送端（[RabbitDomainEventPublisher.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/RabbitDomainEventPublisher.java) 与 [InMemoryDomainEventPublisher.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisher.java)）**：
   - 发布消息时解析 `event.getTenantId()`（兜底 `TenantContextHolder.getTenantId()`），若有效且 `TenantRuntime.isEnabled()`，写入 AMQP `MessageProperties` Header（`X-Tenant-Id`）。
3. **消费端（[AmqpMessageDispatcher.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/AmqpMessageDispatcher.java)）**：
   - 反序列化得到 `event` 后，若 `TenantRuntime.isEnabled()`：按优先级 ① `event.getTenantId()` → ② AMQP Header `X-Tenant-Id` 解析租户 ID；
   - 若取得合法租户 ID，则通过 `TenantContextHolder.runAsTenant(tenantId, () -> ...)` 包裹主监听器 `listener.dispatch(event)` 与死信监听器 `dlqListener.dispatchDeadLetter(event, message)`；结束后自动还原或清理上下文。
   - **全局事件（如 `AccountRegisteredEvent` / `AccountDeletedEvent`）**：这些事件在 `enabled=true` 时可能无绑定业务租户（`tenantId == null`），消费端 `AccountEventApplicationService` 操作的是全局表 `sys_user` 与 `sys_account_lifecycle`，不触碰租户表，因此无需绑定租户即可正常消费。

### 7.5 Redis 缓存、锁、击穿防护与限流（`eagle-redis-starter`）

1. **`RedisCacheConfig`（[RedisCacheConfig.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/config/RedisCacheConfig.java)）**：
   - 使用自定义 `CacheKeyPrefix` 替代默认 `prefixCacheNameWith(...)`：
     - `!TenantRuntime.isEnabled()` 或 `globalCacheNames.contains(cacheName)` 或 `TenantContextHolder.isIgnoreTenant()`：返回 `{keyPrefix}{cacheName}::`（保持原格式）。
     - 否则：取 `TenantContextHolder.getTenantId()`（若无则使用 `UNBOUND_TENANT_ID` 确保不与默认租户 `"0"` 撞 Key），返回 `{keyPrefix}t:{tenantId}:{cacheName}::`。
2. **`RedisDistributedLock`、`CacheProtectionUtil`、`RedisRateLimiter`、`Redisson*Util`**：
   - 在 `eagle-redis-starter` 提供统一内部工具 `TenantRedisKeyResolver.qualify(String rawKey)`：
     - 若 `!TenantRuntime.isEnabled()`、或 `rawKey` 以 `global:` 开头、或 `TenantContextHolder.isIgnoreTenant()`：原样返回 `rawKey`。
     - 否则拼入 `t:{tenantId}:{rawKey}`。
   - 锁前缀变为 `lock:t:{tenantId}:{lockKey}`，避免不同租户相同业务 ID（如角色代码或订单号）互相抢锁或击穿错串数据。

### 7.6 审计日志与接口幂等（`eagle-audit-log-starter` & `eagle-idempotency-starter`）

1. **`eagle-audit-log-starter`**：
   - `AuditLogEntry` 与 `AuditLogEntity` 恢复 `@Column(name = "tenant_id", nullable = false, length = 64) String tenantId`（默认值 `"0"`）。
   - `AuditLogAspect`：若 `TenantRuntime.isEnabled()` 且 `TenantContextHolder.getTenantId()` 有效，写入该 `tenantId`；否则写入 `TenantRuntime.getDefaultTenantId()`（`"0"`）。
   - `AuditLogController`（`@EnableEagleAuditLogController`）：查询接口在 `enabled=true` 时自动限定为当前 `TenantContextHolder.getTenantId()`；仅当调用方持有 `ROLE_super_admin` 且未强制绑定单一租户（或显式带过滤参数）时允许按租户筛选查询。
2. **`eagle-idempotency-starter`**：
   - `IdempotencyAspect`（[IdempotencyAspect.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/aspect/IdempotencyAspect.java)）：在构造 `token:`、`result:`、`biz:` Redis Key 时，当 `TenantRuntime.isEnabled()` 注入 `t:{tenantId}:` 段（同样在获取 Token 端点 `IdempotencyTokenController` 生成/校验范围保持一致，防止租户 A 拿着租户 B 的幂等 Token 或业务 Key 发生碰撞）。

### 7.7 文件存储与对象 Key（`eagle-system-service/file`）

- [FileMetadata.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/domain/model/FileMetadata.java)：基类由 `AuditableEntity` 改为 `TenantAuditableEntity`。
- `FileApplicationService.buildObjectKey(String originalName, String uploadedBy)`：
  - `!TenantRuntime.isEnabled()`：保持现有 `{uploadedBy}/{yyyy/MM/dd}/{uuid}.{ext}`。
  - `TenantRuntime.isEnabled()`：校验当前租户上下文非空，生成 `{tenantId}/{uploadedBy}/{yyyy/MM/dd}/{uuid}.{ext}`（在对象存储物理桶层面实现清晰的目录级隔离，方便后续按租户统计容量或批量清理）。

### 7.8 WebSocket 实时推送与 STOMP 隔离（`eagle-system-service/realtime`）

1. **会话鉴权与订阅校验（[JwtWebSocketChannelInterceptor.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-system-service/src/main/java/com/eagle/system/realtime/infrastructure/websocket/JwtWebSocketChannelInterceptor.java)）**：
   - `CONNECT` 帧：校验 JWT 后，当 `TenantRuntime.isEnabled()` 时提取 `tenant_id` claim（缺失则拒绝连接），存入 `WebSocketUserPrincipal` 及 `accessor.getSessionAttributes()`。
   - `SUBSCRIBE` 帧（`enabled=true` 时）：
     - 订阅公告主题必须匹配 `/topic/tenants/{sessionTenantId}/announcements`，**禁止订阅其他租户的 `/topic/tenants/{other}/**` 与旧全局 `/topic/announcements`**（防跨租户偷听公告）。
     - 若业务含公共聊天室 `/topic/public`，同样按 `/topic/tenants/{sessionTenantId}/public` 校验（`enabled=false` 时保持原 `/topic/announcements`、`/topic/public` 兼容）。
   - `SEND` 帧 / `@MessageMapping` 执行时：从 `SimpMessageHeaderAccessor` 提取 `WebSocketUserPrincipal` 的 `tenantId`，包裹在 `TenantContextHolder.runAsTenant(...)` 中执行。
2. **实时广播与私信路由（[MessageRealtimePushListener.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-services/eagle-system-service/src/main/java/com/eagle/system/realtime/infrastructure/websocket/MessageRealtimePushListener.java)）**：
   - `AnnouncementPublishedEvent`（与 `UserMessageCreatedEvent`）继承 `BaseEvent` 已自动携带 `tenantId`。
   - `onAnnouncementPublished`：`enabled=true` 时推送至 `/topic/tenants/{event.getTenantId()}/announcements`；`enabled=false` 时保持 `/topic/announcements`。
   - **私信用户路由（设计决定）**：由于同一 `accountId` / `userId` 可能先后或同时在两个浏览器标签页分别以租户 A 和租户 B 的 JWT 建立 WebSocket 会话，若仅以 `userId` 作为 `WebSocketUserPrincipal.getName()`，租户 A 的站内信会误推给停留在租户 B 页面的标签页！因此：
     - `enabled=false`：`WebSocketUserPrincipal.getName()` 保持 `userId`（兼容既有契约）。
     - `enabled=true`：`WebSocketUserPrincipal.getName()` 设为 `{tenantId}:{userId}`；`MessageRealtimePushListener.onMessageCreated` 与私信点对点推送同步路由到 `{event.getTenantId()}:{event.getUserId()}`（`ChatController` 私信转发校验发送者与接收者处于当前同一 `tenantId`）。

### 7.9 分布式定时任务约定（`eagle-scheduler-starter`）

- 平台/基础设施清理类任务（如 `OutboxMaintenance`、全库死信扫描或过期清理）：使用 `TenantContextHolder.runIgnoringTenant(...)` 执行跨租户批处理。
- 业务级 `@XxlJob` 定时任务（针对 `@TenantId` 隔离表执行业务统计、消息过期清理等）：当 `TenantRuntime.isEnabled()` 时，通过 `TenantMembershipQuery.findAllActiveTenantIds()` 遍历活跃租户，逐租户使用 `TenantContextHolder.runAsTenant(tenantId, ...)` 执行；`enabled=false` 时直接以默认租户 `"0"` 单次执行。

---

## 8. 业务模块改造清单（`eagle-system-service` & `eagle-auth-service`）

### 8.1 `eagle-system-service` 实体、权限边界与行为改造

- **改用 `TenantBaseAggregateRoot` / `TenantAuditableEntity` 的实体**：
  - `userrole`: `Role`（`sys_role`，同步改 `RoleRepository.findByRoleCode` 语义——由于 `@TenantId` 自动注入，该方法在单租户下查指定租户，但需调整 `@Table` 联合唯一约束注解与索引命名，避免与 `AbstractLayeredArchitectureTest.tableIndexNamesShouldBeGloballyUnique` 冲突）。
  - `file`: `FileMetadata`（`sys_file`）。
  - `message`: `UserMessage`（`user_message`）、`Announcement`（`announcement`）、`UserAnnouncementCursor`（`user_announcement_cursor`）。
  - `log`: `SysLog`（`sys_log`）。
- **全局保留不变的实体**：`User`（`sys_user`）、`Dict`（`sys_dict`）、`DictItemEntity`（`sys_dict_item`）、`DeadLetterRecord`（`sys_dead_letter`，仅补充可空 `tenantId` 字段便于运维检索）。

#### 8.1.1 平台级管理 vs 租户级管理权限边界（已确认）

在现状代码中，全仓管理端点（含平台基础设施接口与租户业务接口）统一使用 `@PreAuthorize("hasRole('admin')")`（以及 `AuthWebSecurityConfig` 中的 `.requestMatchers("/actuator/**").hasRole("admin")`）。开启多租户后，每个租户均有自己的 `admin`，且 `super_admin` 切入普通租户时令牌携带的是 `super_admin` 角色：

1. **角色继承关系（设计决定）**：在 `eagle-resource-server-starter` 与 `eagle-auth-service` 安全配置中引入 Spring Security `RoleHierarchy`：`ROLE_super_admin > ROLE_admin > ROLE_user`，使平台级 `super_admin` 天然具备各租户内所有 `admin` 权限，无需到处改写 `hasAnyRole('admin','super_admin')`。
2. **向后兼容的平台管理员 SpEL 判定 Bean（设计决定）**：在 `eagle-resource-server-starter`（`auth-service` 同样可用）注册轻量权限校验 Bean `eagleAuthz`（`@PreAuthorize("@eagleAuthz.isPlatformAdmin()")`）：
   - 当 `TenantRuntime.isEnabled() == true`：要求当前认证主体持有 `ROLE_super_admin`；
   - 当 `TenantRuntime.isEnabled() == false`：同时兼容 `ROLE_super_admin` 与历史 `ROLE_admin`（保证关闭态下单租户管理员零回归）。
   - 对于 `AuthWebSecurityConfig` 中的 `/actuator/**`，使用自定义 `AuthorizationManager` 复刻同一双模式判定语义。
3. **端点权限划分（已确认）**：
   - **仅限平台超管（使用 `@eagleAuthz.isPlatformAdmin()`）**：
     - `OAuthClientController`（管理全局 `oauth2_client`）
     - `BlacklistController`（管理全局 `auth_blacklist`）
     - `AccountController`（冻结/解冻/解锁全局 `auth_account`）
     - `DictController` 写操作接口（全局共享 `sys_dict` / `sys_dict_item`）
     - `MonitorController.listServices()` 与 `/actuator/**`（服务注册与基础设施监控）
     - `PUT /users/{id}`（后台修改全局共享用户档案）
     - `TenantAdminController`（平台租户 CRUD / 启停）
   - **按租户隔离放行给租户管理员（`admin` + 继承它的 `super_admin`）**：
     - `RoleController`、`AnnouncementAdminController`、`LogController`、`LoginLogController`、`FileApplicationService`、`/api/tenant/members/**`、`AuditLogController`（按当前租户过滤）。
   - **`MonitorController` 在线会话（`/monitor/online-users`）**：给 `OnlineUserInfo`（`auth-service` 与 `system-service` 契约同步）增加 `@Nullable String tenantId`；`enabled=true` 时租户 `admin` 仅能查看并强退本租户在线会话，`super_admin` 可查看并管理全局会话。

#### 8.1.2 全局 `sys_user` 在 `/users/**` 与 `/roles/{id}/users` 的行为收敛（已确认）

- **`GET /users`、`GET /users/query`、`GET /users/{id}`**：`enabled=true` 时仅查询当前租户的活跃 `TenantMember` 关联的 `sys_user`，且返回的角色列表取自 `sys_tenant_member_role`（而非全局 `sys_user_role`），防止任意租户管理员遍历全平台用户的手机号、邮箱、黑名单与在线状态等 PII 数据。
- **`GET /roles/{id}/users`**：`enabled=true` 时改为查询在当前租户 `sys_tenant_member_role` 中持有该 `roleId` 的成员用户。
- **`PUT /users/{id}`（修改他人档案）**：`enabled=true` 时收紧为仅 `super_admin` 可调用（普通用户通过 `PUT /users/me` 自助维护个人档案），防止租户 A 的管理员篡改共享用户档案影响租户 B。
- **`PATCH /users/{id}/roles` / `GET /users/{id}/roles`**：`enabled=true` 时作用于当前租户的 `TenantMember`（调用内部成员角色分配逻辑，校验 `roleIds` 归属当前租户），保持旧后台接口路径可用；`enabled=false` 时保持原 `sys_user_role` + 同步双写租户 `"0"`。

- **单体模式进程内调用补充说明（设计决定）**：[InProcessClientHttpRequestFactory.java](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/eagle-starter/eagle-restclient-starter/src/main/java/com/eagle/http/client/support/InProcessClientHttpRequestFactory.java) 绕过 Servlet `FilterChainProxy`，因此无法依赖外部 `TenantContextFilter` 解析内部 Header；需在 `InProcessClientHttpRequestFactory.executeInternal` 同步保存/隔离/恢复 `TenantContextHolder`（复用 `SecurityContextIsolator` 同构模式），若出站 `HttpHeaders` 显式携带 `X-Tenant-Id` 则在调度期写入，否则清空为未绑定，执行完毕后精准恢复外层请求上下文。
- **授权码登录跨请求租户参数延续（设计决定）**：`POST /login`（有状态 Session）与后续无状态 `POST /oauth2/token`（Authorization Code 兑换）分属不同请求；`AuthorizationCode` 授权流程若需在登录时锁定目标租户，由登录成功处理器将 `targetTenantId` 写入 `OAuth2Authorization` attribute 或登录页将 `tenant_id` 作为 `/oauth2/token` 参数传入，不在无状态的 `/oauth2/token` 依赖 `HttpSession`。

### 8.2 `eagle-auth-service` 改造点

- `OAuth2TokenConfig`：`jwtTokenCustomizer` 写入 `tenant_id`（`enabled=true` 时）并支持 `refresh_token` 读取上一次 `tenant_id` 重校验。
- `EagleUserDetailsServiceImpl`：支持按可选 `targetTenantId` 加载 `EagleUser` 与租户角色。
- `TenantSwitchAuthenticationToken` / `Converter` / `Provider`：实现 `grant_type=tenant_switch`。
- `OAuthClientInitializer` & Flyway 迁移：为标准客户端（Web/App）补充 `tenant_switch` `authorization_grant_types`。
- `AuthWebSecurityConfig` & `AuthInternalSecurityConfig`：挂载 `TenantContextFilter`。

---

## 9. 分阶段实施路线与验证门禁

整个工程拆分为 4 个独立可验证、可本地提交的阶段：

### Phase 1：多租户内核与全链路上下文/中间件透传
- **改动范围**：`eagle-common-starter`（`com.eagle.common.tenant`、`EagleUser`、`SecurityConstants`、`BaseEvent`、`EagleContextPropagatingTaskDecorator`、`TenantContextErrorCode` + i18n）、`eagle-data-jpa-starter`（3 个租户实体基类、`EagleTenantIdentifierResolver`、`JpaConfig`、`IdempotentSharedTableResourceProvider`）、`eagle-resource-server-starter`（`EagleJwtAuthenticationConverter`、`TenantContextFilter`、`RoleHierarchy`、`@eagleAuthz.isPlatformAdmin()`）、`eagle-restclient-starter`（含 `InProcessClientHttpRequestFactory` 租户上下文隔离）、`eagle-amqp-starter`、`eagle-redis-starter`、`eagle-audit-log-starter`、`eagle-idempotency-starter`、`eagle-gateway-service`、`eagle-monolith-service`。
- **验收标准**：所有现有 Starter 单测、Gateway/Monolith 测试、`checkstyleMain` 全绿；`enabled=false` 时全部行为与重构前完全一致；补充全链路跨线程/HTTP/AMQP/Redis/Audit/Idempotency 双模式单测。

### Phase 2：租户领域模型与认证/切换闭环
- **改动范围**：`eagle-system-service` 新增 `tenant` 模块（Flyway 建 `sys_tenant`、`sys_tenant_member`、`sys_tenant_member_role` 表 + 存量 `sys_user` / `sys_user_role` 幂等回填至默认租户 `"0"` + 聚合根/仓储/应用服务/REST API/`TenantDataInitializer`）、`userrole` 监听 `TenantCreatedEvent` 与改造 `AuthorizationInternalController` / `RoleDataInitializer` / `AccountEventApplicationService`（关闭态双写默认租户 `"0"`）；`eagle-auth-service`（`OAuth2TokenConfig`、`EagleUserDetailsServiceImpl`、`tenant_switch` grant、客户端配置及 Flyway、`LoginLogIntegrationEvent.tenantId` 与 `OnlineUserInfo.tenantId`、`/actuator/**` 与平台级控制器权限收敛）。
- **验收标准**：`system-service` 与 `auth-service` 的 `ModulithArchitectureTest`、`LayeredArchitectureTest`、`jacocoTestCoverageVerification`（`*.domain.model >= 60%` 分支覆盖）全绿；执行 `updateEventContracts` 且 `IntegrationEventContractTest` 全绿；验证登录自动选租户、指定租户登录、无租户新用户登录、`refresh_token` 租户停用拦截、`tenant_switch` 换票。

### Phase 3：业务表列级隔离迁移与业务级中间件适配
- **改动范围**：`eagle-auth-service` 与 `eagle-system-service` Flyway 脚本为 7 张租户隔离表添加 `tenant_id`、迁移联合唯一约束与前导索引（`sys_dead_letter` 保持全局表仅补充可空 `tenant_id` 检索列）；6 个租户业务实体切换基类；`sys_log` 无租户登录失败事件归入 `"0"`；`UserController` / `RoleController.getUsersByRole` / `MonitorController` 按租户收敛；`file` 模块 OSS `objectKey` 隔离；`realtime` WebSocket STOMP 主题与 `{tenantId}:{userId}` 会话路由隔离；`operations` / `log` / `message` 跨租户边界测试。
- **验收标准**：全服务离线单测、Flyway SQL 与 Hibernate 实体映射一致性校验、跨租户读写/WebSocket/文件访问隔离测试全绿。

### Phase 4：全仓联调、防腐蚀门禁与文档/脚手架同步
- **改动范围**：
  - 在 `AbstractLayeredArchitectureTest`（或系统级契约测试）增加守护规则（如禁止对租户隔离实体使用暴露全局唯一约束的错误命名等）。
  - `build-logic` `scaffoldService` 模板与 `.agents/skills/eagle-cloud/`（含 `docs/EagleStarter集中索引.md`、`eagle-services/docs/service-modules.md`）补充多租户配置与开发指南。
  - 更新 `eagle-smoke-test` 验证开启/关闭双模式端到端冒烟（受本地 Docker 可用性约束则显式说明）。
- **全检命令**：
  ```bash
  ./gradlew checkstyleMain
  ./gradlew build jacocoTestCoverageVerification
  ./gradlew -p build-logic test && ./gradlew verifyServiceTemplate
  ./gradlew :eagle-services:eagle-auth-service:test --tests "*IntegrationEventContractTest"
  ./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
  ```

---

## 10. 留给后续实现阶段决定的细节（What's left to the builder）

1. 各模块内部 Repository 查询方法的具体派生命名与分页 Projection 类结构。
2. 单元测试与 Slice 测试内部 Mock / Fake / Builder Fixture 的组织方式。
3. 新增 Controller 接口的 OpenAPI `@Operation` / `@ApiResponse` 详细文案与示例。
4. `eagle-monolith-service` 与微服务配置文件（`application*.yml`）中 `eagle.tenant` 注释占位示例的具体排版。
