# eagle-audit-log-starter — 操作审计日志（@AuditLog）

## 何时使用

- 登录 / 登出、权限变更、配置修改、敏感数据导出或删除等需要留痕的操作
- 需要通过 `@AuditLog` 切面异步采集操作者、耗时、IP、参数、异常并落库或对接外部日志系统
- 需要在管理后台按模块、操作者、时间范围分页查询审计记录

## 何时不要使用

- 仅用于开发排查的普通运行日志 → 直接使用 SLF4J
- 强事务审计流水（与业务表必须同事务原子提交）→ 在业务服务内直接写审计实体，本 starter 的事件监听为 `@Async` 异步执行且异常静默吞掉（保证审计不干扰主业务）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-audit-log-starter')
// 需要将审计日志持久化到 eagle_audit_log 表时再引入：
implementation project(':eagle-starter:eagle-data-jpa-starter')
```

- 引入即自动装配切面 `AuditLogAspect` 与事件监听 `AuditLogEventListener`。
- Starter 已内置 `eagle_audit_log` 建表 Flyway 脚本（PostgreSQL 16：`classpath:db/audit/postgresql`；MySQL 8.4：`classpath:db/audit/mysql`），将对应路径加入服务的 `spring.flyway.locations` 即可。
- 无 JPA 时降级为 `LoggingAuditLogHandler`（输出到应用日志）；类路径存在 `JpaRepository` 与 `EntityManager` 时自动启用 `JpaAuditLogHandler` 持久化到 `eagle_audit_log` 表。
- 类路径存在 `SecurityContextHolder` 与 `Jwt` 时自动注册 `SecurityAuditLogUserProvider`；否则降级为匿名用户 `"anonymous"`。
- 如需对外暴露 `/audit-logs` 与 `/audit-logs/{id}` 查询接口（仅 Servlet Web + JPA 环境），需在主应用类或配置类显式标注 **`@EnableEagleAuditLogController`**（默认不暴露，防止微服务无意开放端点）。

```yaml
eagle:
  audit-log:
    permit-role: admin          # 查询接口所需角色名（无需 ROLE_ 前缀）
    max-args-length: 2000       # 请求参数 JSON 最大长度，超出截断
    max-result-length: 2000     # 返回结果 JSON 最大长度，超出截断
```

## 核心 API

| 类 / 注解 | 用途 |
|---|---|
| `@AuditLog(module, action, logArgs, logResult)` | 标注在 Spring Bean 的 `public` 方法上；`logArgs` 默认 `true`，`logResult` 默认 `false` |
| `@EnableEagleAuditLogController` | 标注在主类或配置类上，启用 `AuditLogController`（`GET /audit-logs`、`GET /audit-logs/{id}`） |
| `AuditLogEntry` | 切面采集的事件载荷 DTO（`operatorId`、`operatorName`、`module`、`action`、`requestArgs`、`responseData`、`clientIp`、`userAgent`、`costMs`、`success`、`errorMessage`、`occurredAt`） |
| `AuditLogRecord` | JPA 持久化实体，对应表 `eagle_audit_log`（含 `service_id` 字段及 `occurred_at` / `operator` / `module` 索引） |
| `AuditLogHandler` | 持久化扩展点 `void handle(AuditLogEntry entry)`，默认实现 `JpaAuditLogHandler` / `LoggingAuditLogHandler` |
| `AuditLogUserProvider` | 用户上下文扩展点 `getCurrentUserId()` / `getCurrentUserName()` |
| `SecurityAuditLogUserProvider` | 默认用户提供器：从 `SecurityContextHolder` 中提取 JWT `user_id` claim → `sub` → `Authentication.getName()` |
| `AuditLogRepository` | `JpaRepository<AuditLogRecord, Long>` + `JpaSpecificationExecutor<AuditLogRecord>` |
| `AuditLogSpecification` | 条件构造器：`moduleEquals`、`actionLike`、`operatorIdEquals`、`operatorNameLike`、`successEquals`、`occurredBetween` |
| `AuditLogQueryRequest` / `AuditLogResponse` | 审计查询条件与响应 DTO |

## 最小示例

```java
// 1) 主类按需开启审计查询接口（可选）
@SpringBootApplication
@EnableEagleAuditLogController
public class SystemApplication {
    public static void main(String[] args) {
        SpringApplication.run(SystemApplication.class, args);
    }
}

// 2) 业务方法标注 @AuditLog
@Service
@RequiredArgsConstructor
public class RoleApplicationService {

    @AuditLog(module = "权限管理", action = "分配角色")
    @Transactional(rollbackFor = Exception.class)
    public void assignRoles(Long userId, Set<Long> roleIds) {
        // 业务逻辑
    }

    // 涉及密码、密钥、Token 等敏感入参务必关闭 logArgs
    @AuditLog(module = "用户管理", action = "重置密码", logArgs = false)
    public void resetPassword(Long userId, String newPassword) {
        // 业务逻辑
    }
}

// 3) 自定义 AuditLogHandler 替换默认行为（如转发 MQ / 外部审计系统）
@Component
public class CustomAuditLogHandler implements AuditLogHandler {

    @Override
    public void handle(AuditLogEntry entry) {
        // 自定义持久化或转发逻辑
    }
}
```

> 说明：`AuditLogAspect` 当前直接记录 `@AuditLog.action()` 的字符串字面量，**不解析 SpEL 表达式**；`EagleAuditLogJpaAutoConfiguration` 通过 `AutoConfigurationPackages` 追加扫描审计实体与仓储包，不会屏蔽业务服务自身的实体与 Repository 扫描。

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.audit-log.max-args-length` | int | `2000` | 请求参数 JSON 序列化最大字符数，超出追加 `...[truncated]` |
| `eagle.audit-log.max-result-length` | int | `2000` | 返回结果 JSON 序列化最大字符数，超出追加 `...[truncated]` |
| `eagle.audit-log.permit-role` | String | `admin` | `AuditLogController` `@PreAuthorize("hasRole(@auditLogProperties.permitRole)")` 所需角色 |

## 常见错误

- ❌ 同类内部方法自调用加 `@AuditLog` → ✅ 切面基于 Spring AOP 代理，必须经由容器代理调用 `public` 方法
- ❌ 密码、密钥接口未设置 `logArgs = false` → ✅ 入参会被 Jackson 序列化写入 `request_args`
- ❌ 未加 `@EnableEagleAuditLogController` 却请求 `/audit-logs` → ✅ 查询接口默认关闭，需显式标注启用
- ❌ 以为 `JpaAuditLogHandler` 自动建表 → ✅ 生产库 `ddl-auto: validate`，需在服务自己的 Flyway 迁移脚本中创建 `eagle_audit_log` 表

## 关联规则

- `.agents/rules/05-security.md` — 审计日志与敏感数据脱敏规范
