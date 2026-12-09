# Eagle Cloud 多租户 Phase 3（业务表列级隔离与业务中间件适配）实施计划

**Goal:** 完成 `eagle-system-service` 剩余业务表与业务模块的列级多租户隔离（`sys_file`、`user_message`、`announcement`、`user_announcement_cursor`、`sys_log` + `sys_dead_letter` 运维元数据列），打通 `UserController` / `RoleController` / `MonitorController` 按当前租户数据收敛、Redisson 公告缓存分租户隔离、`file` OSS `{tenantId}/` 对象路径隔离及 `realtime` STOMP WebSocket 多租户会话与广播隔离；同步补齐 `eagle-auth-service` 存量客户端 `tenant_switch` 授权迁移。

**Spec:** [2026-12-08-multi-tenancy-design.md](file:///Users/sunshixiong/Work/easy-mind/eagle-cloud/docs/superpowers/specs/2026-12-08-multi-tenancy-design.md)（覆盖第 4.3、7.7、7.8、8.1.1、8.1.2 节与第 9 节 Phase 3 范围）。

## Global Constraints

- 所有新建/修改的生产 Java 接口及其方法须编写中文 Javadoc（`checkstyleMain` 门禁）；`interfaces.dto` 顶层 DTO 为 Java `record`。
- 实体索引名称 `@Index(name = ...)` 必须在服务内全局唯一；JPA 变更必须与 Flyway PostgreSQL 脚本 1:1 对齐。
- 默认 `eagle.tenant.enabled=false` 时所有既有行为与测试保持 100% 向后兼容。
- 任何修改 `TenantContextHolder`、`TenantRuntime` 或 `SecurityContextHolder` 的测试必须在 `@AfterEach` 中清理恢复。

---

### Task 1: Flyway DDL 迁移与业务实体 `@TenantId` 切换

**Files:**
- Create: `eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612090001__add_business_table_tenant_isolation.sql`
- Create: `eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612090001__grant_tenant_switch_to_clients.sql`
- Modify: `FileMetadata.java`（继承 `TenantAuditableEntity`，更新索引 `idx_file_tenant_uploaded_by`）
- Modify: `UserMessage.java`（继承 `TenantBaseAggregateRoot<UserMessage>`，迁移唯一约束 `uk_user_message_tenant_biz_key` 与前导索引）
- Modify: `Announcement.java`（继承 `TenantBaseAggregateRoot<Announcement>`，更新前导索引）
- Modify: `UserAnnouncementCursor.java`（继承 `TenantAuditableEntity`，迁移唯一约束 `uk_user_announcement_cursor_tenant_user`）
- Modify: `SysLog.java`（继承 `TenantBaseEntity`，保留 `uk_sys_log_event_id`，更新前导索引）
- Modify: `DeadLetterRecord.java`, `DeadLetterStore.java`, `DeadLetterStoreAdapter.java`（新增可空 `tenantId` 检索元数据列）
- Verify: `:eagle-services:eagle-system-service:checkstyleMain :eagle-services:eagle-system-service:test` 与 `:eagle-services:eagle-auth-service:test`
- Commit: `feat(data): migrate business entities and Flyway schemas to tenant isolation`

---

### Task 2: `file` 与 `log` 模块多租户隔离与兜底策略

**Files:**
- Modify: `FileApplicationService.java`（`enabled=true` 时强制当前租户上下文并生成 `{tenantId}/{uploadedBy}/{yyyy/MM/dd}/{uuid}.{ext}` 对象 Key）
- Modify: `SystemLogApplicationService.java`（移除方法级外层 `@Transactional(REQUIRES_NEW)` 导致的 Session 提前绑定问题，显式在 `TenantContextHolder.runAsTenant(effectiveTenantId, ...)` 内部开 `REQUIRES_NEW` 事务；登录失败或无绑定租户回落默认租户 `"0"`）
- Modify: `AuthLoginDlqListener.java`（传递 `event.getTenantId()` 到 `DeadLetterStore`）
- Modify / Create Tests: `FileApplicationServiceTest.java`, `SystemLogTenantIsolationTest.java`, `AuthLoginDlqListenerTest.java`
- Commit: `feat(system): isolate OSS file keys and route unbound login logs to default tenant`

---

### Task 3: `message` 模块与 Redisson 公告缓存多租户隔离

**Files:**
- Modify: `AnnouncementCache.java`（使用 `TenantRedisKeyResolver.qualify(...)` 隔离 `announcement:active:v1` 与 `announcement:cursor:v1:{userId}`，避免原生 Redisson 桶跨租户串公告）
- Create / Modify Tests: `AnnouncementCacheTenantTest.java`, `MessageTenantIsolationTest.java`（验证 H2 / JPA `@TenantId` 下同 `bizKey` / `userId` 在不同租户互不冲突且隔离查询，及 `AnnouncementCache` 分租户 key 读写与失效）
- Commit: `feat(message): isolate announcement Redisson cache and verify tenant message isolation`

---

### Task 4: `userrole` 与 `operations` 租户视角收敛

**Files:**
- Modify: `UserRepository.java`, `UserSpecification.java`, `UserPageLocalQuery.java`, `UserApplicationService.java`, `RoleApplicationService.java`, `UserRoleStatisticsApplicationService.java`
  - `enabled=true` 时，`queryUsers`、`getUserById`、`getUserRoles`、`getUsersByRoleId` 仅查询并展示当前租户活跃 `TenantMember` 及其在 `sys_tenant_member_role` 绑定的角色，跨租户访问返回 `USER_NOT_FOUND`。
  - `UserRoleStatisticsApplicationService.countSince` 在 `enabled=true` 时按当前租户成员范围统计本租户用户数，不泄漏全平台账号总数。
- Modify: `MonitorApplicationService.java`
  - `enabled=true` 时，非 `ROLE_super_admin` 仅查看与统计当前租户在线会话；`forceLogout` 校验目标会话归属当前租户，禁止跨租户强制下线。
- Tests: `UserRoleTenantScopingTest.java`, `MonitorTenantScopingTest.java`（同步适配受影响现有单测）
- Commit: `feat(system): scope user, role, and online monitor queries to active tenant`

---

### Task 5: `realtime` STOMP WebSocket 多租户隔离与 Phase 3 验收

**Files:**
- Modify: `JwtWebSocketChannelInterceptor.java`（`enabled=true` 时校验 `tenant_id` claim、构造 `{tenantId}:{userId}` `WebSocketUserPrincipal`，校验 `/topic/tenants/{tenantId}/...` 订阅拦截跨租户及旧全局公告/公聊频道，并实现 `ExecutorChannelInterceptor` 在 `@MessageMapping` 工作线程绑定与恢复 `TenantContextHolder`）
- Modify: `WebSocketUserPrincipal.java`（持有 `@Nullable String tenantId` 属性）
- Modify: `MessageRealtimePushListener.java` & `WebSocketSessionManager.java`（`enabled=true` 时全员公告推 `/topic/tenants/{tenantId}/announcements`，公共聊天推 `/topic/tenants/{tenantId}/public`，私信路由至 `{tenantId}:{userId}`）
- Modify: `ChatController.java`（`enabled=true` 时校验发送者具备有效租户上下文）
- Tests: `WebSocketTenantIsolationTest.java`
- Full Verification: `./gradlew checkstyleMain build jacocoTestCoverageVerification`
- Commit: `feat(realtime): isolate STOMP WebSocket topics, principals, and dispatch threads by tenant`
