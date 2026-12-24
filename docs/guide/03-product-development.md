# 03 · 产品开发实战（从 0 到 1）

> 上一篇：[02 · 本地快速上手与排错](02-quick-start.md) · 下一篇：[04 · 架构规范与四大工程门禁](04-architecture-and-conventions.md)

本手册提供开工前的落地方式决策表，并以一个多租户「工单（`ticket`）」模块为例，完整走通 **建模块 → 聚合根 → 错误码与 i18n → Flyway → Repository & 用例 → REST Controller → 跨模块/跨服务协作 → 接入运行与门禁测试** 的全闭环。

---

## 一、开工前决策：4 种产品落地方式怎么选

| 落地方式 | 推荐命令 | 适用场景 | 详细参数文档 |
|---|---|---|---|
| **1. 整仓换标导出新产品** | `./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud --init-git` | 启动全新独立产品，彻底替换包名、插件 ID、配置前缀与品牌 | [新建项目与模块指南](../新建项目与模块指南.md#一创建新项目整仓导出-exportprojecttemplate) |
| **2. 同仓新建独立微服务** | `./gradlew scaffoldService -Pname=order -Pport=8083 -PmgmtPort=18083 -PerrorCodeBase=50000 -Pfeatures=jpa,redis,amqp` | 在当前平台大仓新增独立部署服务（自动配齐 4 大门禁与 Profile） | [新建项目与模块指南](../新建项目与模块指南.md) |
| **3. 外部独立仓新建微服务** | `./gradlew scaffoldService -Pmode=standalone -PtargetDir=../acme/acme-order-service -Pgroup=com.acme ...` | 下游业务仓消费私服 Nexus 的 `eagle-bom` 与约定插件 | [Gradle 发布与使用指南](../Gradle发布与使用指南.md) |
| **4. 现有服务内新增业务模块** | `./gradlew scaffoldModule -PmoduleName=ticket -PmoduleLevel=L2` | 在 `eagle-system-service` 或已有业务服务中扩展有界上下文（先合后拆） | [服务模块地图](../../eagle-services/docs/service-modules.md) |

---

## 二、从 0 到 1 开发一个多租户业务模块（以 `ticket` 为例）

### 目录骨架（DDD 四层 + Spring Modulith）

```text
com.eagle.system.ticket/
├── package-info.java                              # @ApplicationModule + @NullMarked
├── interfaces/
│   ├── controller/
│   │   ├── package-info.java                      # @NullMarked
│   │   └── TicketController.java                  # 无 ApiResult 包装，只做校验与封装
│   └── dto/
│       ├── package-info.java                      # @NullMarked
│       ├── request/CreateTicketRequest.java       # Java record + Bean Validation
│       └── response/TicketResponse.java           # Java record（禁暴露 Entity）
├── application/
│   ├── command/CreateTicketCommand.java           # Java record
│   └── service/TicketApplicationService.java      # @Transactional 编排，禁事务内远程调用
├── domain/
│   ├── event/TicketCreatedEvent.java              # 继承 BaseEvent（@NamedInterface("event")）
│   ├── model/
│   │   ├── Ticket.java                            # 继承 TenantBaseAggregateRoot<Ticket>
│   │   └── enums/
│   │       ├── TicketStatus.java                  # EnumType.STRING
│   │       └── TicketErrorCode.java               # implements ErrorCode（50000+ 号段）
│   └── repository/TicketRepository.java           # 领域仓储接口（中文 Javadoc）
└── infrastructure/
    └── persistence/
        ├── JpaTicketRepository.java               # Spring Data JPA
        └── TicketRepositoryAdapter.java           # 实现 domain/repository
```

### Step 1：声明 Modulith 边界与 `@NullMarked`

```java
// com/eagle/system/ticket/package-info.java
@org.jspecify.annotations.NullMarked
@org.springframework.modulith.ApplicationModule(
        displayName = "工单管理",
        allowedDependencies = {"tenant::query"}
)
package com.eagle.system.ticket;
```

> NullAway 要求**每个生产子包**都在 `package-info.java` 中声明 `@NullMarked`，可空字段/参数/返回值显式标注 `@Nullable`，包内禁止冗余 `@NonNull`。

### Step 2：编写多租户聚合根（无 public setter、禁物理外键）

```java
@Entity
@Table(name = "sys_ticket", indexes = {
        @Index(name = "uk_sys_ticket_tenant_no", columnList = "tenant_id, ticket_no", unique = true),
        @Index(name = "idx_sys_ticket_tenant_status", columnList = "tenant_id, status")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Ticket extends TenantBaseAggregateRoot<Ticket> {

    @Column(name = "ticket_no", nullable = false, length = 64)
    private String ticketNo;

    @Column(name = "title", nullable = false, length = 128)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private TicketStatus status;

    @Version
    private Long version;

    public static Ticket open(String ticketNo, String title) {
        if (title == null || title.isBlank()) {
            throw TicketErrorCode.TICKET_TITLE_REQUIRED.toDomainException();
        }
        Ticket ticket = new Ticket();
        ticket.ticketNo = ticketNo;
        ticket.title = title.trim();
        ticket.status = TicketStatus.OPEN;
        ticket.registerEvent(new TicketCreatedEvent(ticketNo));
        return ticket;
    }

    public void close() {
        if (this.status == TicketStatus.CLOSED) {
            throw TicketErrorCode.TICKET_ALREADY_CLOSED.toDomainException();
        }
        this.status = TicketStatus.CLOSED;
    }
}
```

- **切记**：JPA 实体严禁 `@Data` / `@Builder`；多租户表直接继承 `TenantBaseAggregateRoot<T>`，**禁止**手写 `@TenantId` 或暴露 `public setTenantId`；审计字段为 `createBy / updateBy / createTime / updateTime`。

### Step 3：定义 `ErrorCode` 枚举与双语 i18n

业务域错误码统一从 **`50000–89999`** 取号（详见 [.agents/rules/03-api-error.md](../../.agents/rules/03-api-error.md) 号段表）：

```java
public enum TicketErrorCode implements ErrorCode {
    TICKET_NOT_FOUND(50001, "error.ticket.not_found", "工单不存在"),
    TICKET_TITLE_REQUIRED(50002, "error.ticket.title_required", "工单标题不能为空"),
    TICKET_ALREADY_CLOSED(50003, "error.ticket.already_closed", "工单已关闭");

    private final ErrorCode.Meta meta;

    TicketErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override
    public ErrorCode.Meta meta() {
        return meta;
    }
}
```

同步在 `src/main/resources/i18n/ticket-messages_zh_CN.properties` 与 `ticket-messages_en.properties` 补齐同名 key（双语键由测试门禁校验完全一致）。

### Step 4：编写 Flyway 迁移脚本

在 `src/main/resources/db/migration/system/V202612240001__create_sys_ticket.sql` 新增脚本（多租户查询索引以 `tenant_id` 为前导列，禁用物理外键）：

```sql
CREATE TABLE sys_ticket (
    id          BIGINT PRIMARY KEY,
    tenant_id   VARCHAR(64)  NOT NULL,
    ticket_no   VARCHAR(64)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    status      VARCHAR(32)  NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    create_by   BIGINT,
    update_by   BIGINT,
    create_time TIMESTAMP    NOT NULL,
    update_time TIMESTAMP    NOT NULL
);

CREATE UNIQUE INDEX uk_sys_ticket_tenant_no ON sys_ticket (tenant_id, ticket_no);
CREATE INDEX idx_sys_ticket_tenant_status ON sys_ticket (tenant_id, status);
```

### Step 5：编写 Repository 接口与 Application Service

- **所有生产源码 Java `interface` 及其方法必须写中文 Javadoc**（`checkstyleMain` 强制校验）：

```java
/**
 * 工单领域仓储端口，提供租户隔离的工单持久化与查询能力。
 */
public interface TicketRepository {

    /**
     * 按主键查询当前租户下的工单。
     *
     * @param id 工单主键
     * @return 工单聚合，不存在时返回空
     */
    Optional<Ticket> findById(Long id);

    /**
     * 持久化工单聚合。
     *
     * @param ticket 待保存工单
     * @return 保存后的工单聚合
     */
    Ticket save(Ticket ticket);
}
```

- 应用服务写用例加 `@Transactional(rollbackFor = Exception.class)`，只读加 `@Transactional(readOnly = true)`，资源不存在统一用 `toNotFoundException()`（404），越权用 `toForbiddenException()`（403），**禁止在事务内发起远程 HTTP 调用**。

### Step 6：编写 REST Controller 与 `record` DTO

```java
@Tag(name = "工单管理", description = "多租户工单创建与状态流转")
@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
public class TicketController {

    private final TicketApplicationService ticketService;

    @Operation(summary = "创建工单", responses = {
            @ApiResponse(responseCode = "201", description = "创建成功"),
            @ApiResponse(responseCode = "400", description = "TICKET_TITLE_REQUIRED(50002)")
    })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Idempotent(mode = IdempotentMode.HEADER)
    @AuditLog(module = "ticket", action = "CREATE")
    public TicketResponse create(@Valid @RequestBody CreateTicketRequest request) {
        return TicketResponse.of(ticketService.create(request.toCommand()));
    }
}
```

- 公开接口放行配在 `eagle.resource-server.permit-paths` 并在方法上加空 `@SecurityRequirements`，禁止写 `@PreAuthorize("permitAll()")` 或 `@PreAuthorize("isAuthenticated()")`。
- 新增/变更对外 Controller、DTO 或 ErrorCode 后，在仓库根目录执行 `./gradlew updateOpenApiContracts`<!-- fullstack:start -->（全栈同步直接运行 `make api`）<!-- fullstack:end -->。

### Step 7：跨模块与跨服务协作范式

| 协作场景 | 唯一合法路径 |
|---|---|
| 同服务同步读 | 上游通过 `@NamedInterface("query")` 暴露 OHS，下游在 `infrastructure/adapter/` 编写 ACL（禁透传上游 DTO） |
| 同服务异步通知 | 发布 `BaseEvent`（`@NamedInterface("event")`），下游 `@TransactionalEventListener(AFTER_COMMIT)` 响应 |
| 跨服务同步读 | 被调方暴露 `/internal/**` + `InternalServiceSecurity`，调用方在业务域 `infrastructure/remote/` 用 `RestClient` + `@HttpExchange`（事务外调用） |
| 跨服务异步写 | 聚合根 `registerEvent()` → Namastack Outbox → RabbitMQ，消费端独立声明 `XxxMessage` 并按 `eventId` 幂等 |

### Step 8：新微服务接入单体与网关清单

- 接入 `eagle-monolith-service`：按 [单体接入 4 步清单](../../eagle-services/eagle-monolith-service/README.md#新增业务微服务接入单体壳清单) 完成依赖、`@ComponentScan`、OpenAPI 分组与配置合并（Flyway、i18n、本地 `@XxlJob` 自动发现）。
- 接入 `eagle-gateway-service`：按 [网关新增下游服务步骤](../../eagle-services/eagle-gateway-service/README.md#新增下游服务) 配置 Consul metadata（`spring-doc`）与显式路由。

### Step 9：编写单测并跑通四大门禁

```bash
# 单测 + Checkstyle + ArchUnit + Spring Modulith + 覆盖率门禁（完全离线可跑）
./gradlew :eagle-services:eagle-system-service:checkstyleMain \
          :eagle-services:eagle-system-service:test \
          :eagle-services:eagle-system-service:jacocoTestCoverageVerification
```
<!-- fullstack:start -->

> 如需同步交付前端页面，运行 `make api` 后按 [web/.agents/skills/eagle-web-module/SKILL.md](../../web/.agents/skills/eagle-web-module/SKILL.md) 编写 FSD Lite 垂直切片与 MSW 契约测试，最后在根目录执行 `make check`。
<!-- fullstack:end -->
