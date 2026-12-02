---
name: eagle-audit-log
description: Use when adding operation audit logging in eagle-cloud projects — @AuditLog annotation on service/controller methods, AuditLogHandler (JpaAuditLogHandler persists to eagle_audit_log, LoggingAuditLogHandler), AuditLogUserProvider, async event-driven via AuditLogEventListener, and optional AuditLogController via @EnableEagleAuditLogController
---

# eagle-audit-log-starter — 操作审计日志

## 何时使用

- 登录 / 登出、权限变更、敏感数据导出、聚合根删除等必须留存审计记录
- 需要通过 `/audit-logs` 分页与详情接口查询操作历史
- 替代“手工在每个方法里写 `log.info`”的散乱审计

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-audit-log-starter')
// 需要持久化到 PostgreSQL 表 eagle_audit_log 时同时引入：
implementation project(':eagle-starter:eagle-data-jpa-starter')
```

```yaml
eagle:
  audit-log:
    permit-role: admin          # 查询接口所需角色（主类标注 @EnableEagleAuditLogController 时生效）
    max-args-length: 2000       # 请求参数序列化截断长度
    max-result-length: 2000     # 返回值序列化截断长度
```

如需暴露 `/audit-logs` 分页与详情查询接口，请在主应用类或配置类上标注 `@EnableEagleAuditLogController`。

## 自动配置与核心 API

| 类 / 接口 | 用途 |
|---|---|
| `@AuditLog` | 方法注解，声明需要审计的操作（`module`、`action`、`logArgs`、`logResult`） |
| `AuditLogAspect` | AOP 切面，采集方法入参/返回值/耗时/异常并发布 `AuditLogEvent` |
| `AuditLogEvent` / `AuditLogEventListener` | 事件模型与异步监听器（由 `EagleAuditLogAutoConfiguration` 注册） |
| `AuditLogEntry` | 切面采集的传输模型（含 `operatorId`、`operatorName`、`module`、`action`、`costMs` 等） |
| `AuditLogHandler` | 持久化扩展点：`void handle(AuditLogEntry entry)`，可自定义 `@Primary` Bean 覆盖 |
| `JpaAuditLogHandler` | JPA 实现，将 `AuditLogEntry` 转为 `AuditLogRecord` 持久化到 `eagle_audit_log`（`EagleAuditLogJpaAutoConfiguration`） |
| `LoggingAuditLogHandler` | 兜底实现，无 JPA 时降级输出结构化日志 |
| `AuditLogUserProvider` | SPI，返回当前操作人 ID 与用户名 |
| `SecurityAuditLogUserProvider` | 默认安全实现，从 `SecurityContextHolder` 读取当前用户（`EagleAuditLogSecurityAutoConfiguration`） |
| `AuditLogRecord` | 审计日志持久化 `@Entity`（映射 `eagle_audit_log`，不可变记录） |
| `AuditLogRepository` / `AuditLogSpecification` | JPA 仓储与条件构造器（`moduleEquals`、`actionLike`、`operatorIdEquals`、`operatorNameLike`、`successEquals`、`occurredBetween`） |
| `AuditLogController` / `AuditLogApplicationService` | 审计日志查询端点与服务（需 `@EnableEagleAuditLogController` 激活） |

> 自动配置优先级：`EagleAuditLogJpaAutoConfiguration` 与 `EagleAuditLogSecurityAutoConfiguration` 标注了 `@AutoConfigureBefore(EagleAuditLogAutoConfiguration.class)`，保证在主配置注册兜底 Bean 之前装配真实实现。

## `@AuditLog` 注解

```java
// 标注在 public Service 或 Controller 方法上
@AuditLog(
    module = "订单管理",
    action = "创建订单",
    logArgs = true,         // 是否记录入参（敏感接口设 false）
    logResult = false       // 是否记录返回值
)
@Transactional(rollbackFor = Exception.class)
public OrderResponse createOrder(CreateOrderRequest request) { ... }
```

- `action` 支持 SpEL（引用方法参数）：`action = "删除用户 #userId"`
- 敏感方法（密码修改、密钥操作）务必 `logArgs = false`

## 最小示例

```java
// 1) 标注业务方法
@Service
@RequiredArgsConstructor
public class RoleApplicationService {

    @AuditLog(module = "权限管理", action = "分配角色")
    @Transactional(rollbackFor = Exception.class)
    public void assignRoles(Long userId, Set<Long> roleIds) {
        // 业务逻辑...
    }

    @AuditLog(module = "用户管理", action = "删除用户 #userId", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void deleteUser(Long userId) {
        // 业务逻辑...
    }
}

// 2) 自定义 AuditLogHandler（覆盖默认 JPA/日志行为，注意参数是 AuditLogEntry）
@Component
@Primary
@RequiredArgsConstructor
public class MqAuditLogHandler implements AuditLogHandler {

    private final DomainEventPublisher publisher;

    @Override
    public void handle(AuditLogEntry entry) {
        publisher.publish("audit_log_events", entry);
    }
}

// 3) 查询审计日志（注入 AuditLogRepository + AuditLogSpecification）
@Service
@RequiredArgsConstructor
public class AuditQueryService {

    private final AuditLogRepository auditLogRepository;

    @Transactional(readOnly = true)
    public Page<AuditLogRecord> queryByOperator(String operatorId, Pageable pageable) {
        return auditLogRepository.findAll(
                AuditLogSpecification.operatorIdEquals(operatorId), pageable);
    }
}
```

## `eagle_audit_log` 表结构

表名固定为 `eagle_audit_log`（每个开启 JPA 审计的服务在各自数据库通过 Flyway 脚本建表）：

| 字段 | 说明 |
|---|---|
| `id` | 主键 ID |
| `service_id` | 来源服务（`spring.application.name`） |
| `operator_id` | 操作人 ID |
| `operator_name` | 操作人姓名 |
| `module` | 所属模块 |
| `action` | 操作描述 |
| `request_args` | 请求参数 JSON（`TEXT`） |
| `response_data` | 返回结果 JSON（`TEXT`，可选） |
| `client_ip` | 客户端 IP |
| `user_agent` | 浏览器标识 |
| `cost_ms` | 执行耗时（毫秒） |
| `success` | 是否成功 |
| `error_message` | 异常信息（`TEXT`） |
| `occurred_at` | 操作发生时间 |

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.audit-log.max-args-length` | int | `2000` | 请求参数序列化最大长度 |
| `eagle.audit-log.max-result-length` | int | `2000` | 响应数据序列化最大长度 |
| `eagle.audit-log.permit-role` | String | `"admin"` | `AuditLogController` 查询所需角色 |

## 常见错误

- ❌ `@AuditLog` 标在私有方法上 → ✅ 必须是 `public` 方法且通过 Spring 代理调用（同类内部自调用无效）
- ❌ 敏感接口未设 `logArgs = false` → ✅ 密码、Token 字段会被序列化进 `request_args`
- ❌ 误以为表名是 `t_audit_log` 或存在租户字段 → ✅ 现网表名为 `eagle_audit_log`，无租户字段（多租户已移除）
- ❌ 异步监听未执行 → ✅ 确认 `taskExecutor` Bean 已注册（`eagle-common-starter` 默认注册）
- ❌ 使用不存在的 `TenantAwareSecurityAuditLogUserProvider` → ✅ 统一使用 `SecurityAuditLogUserProvider`

## 关联规则

- `.agents/rules/05-security.md` — 审计日志与敏感字段规范
- `.agents/rules/04-data.md` — Flyway 迁移与表命名规范
