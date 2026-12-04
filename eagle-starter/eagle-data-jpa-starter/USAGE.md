# eagle-data-jpa-starter — JPA Auditing 自动填充 + Hibernate 批量/慢 SQL 优化

## 何时使用

- 业务模块使用 JPA / Hibernate
- 自动填充审计字段（`createBy / updateBy / createTime / updateTime`），从 `EagleUser` 取当前用户 ID
- 类型安全配置 Hibernate 批量写入和慢 SQL 阈值

## 何时不要使用

- 模块无关系型数据库持久化需求（纯 Redis / ES / MQ 模块）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-data-jpa-starter')
```

> 默认传递 `runtimeOnly 'org.postgresql:postgresql'` 驱动；`spring-security-core` 为 `compileOnly`。

```yaml
spring.datasource:
  url: ${DB_URL:jdbc:postgresql://localhost:5432/eagle}
  username: ${DB_USER:postgres}
  password: ${DB_PASSWORD:}

spring.jpa:
  hibernate.ddl-auto: validate         # 生产 validate；开发 none
  open-in-view: false
  show-sql: false                      # 打印 SQL 请使用 Spring Boot 原生配置

eagle.jpa:
  batch-size: 100
  order-inserts: true
  order-updates: true
  slow-query-threshold-millis: 2000
```

## 核心 API

| 类 | 用途 |
|---|---|
| `BaseAggregateRoot<T>` | 聚合根基类（`com.eagle.datajpa.base`）：`Long id`（`IDENTITY` 自增）+ 审计字段（`createBy / updateBy / createTime / updateTime`）+ `@Version Long version` + `registerEvent()` |
| `AssignedIdAggregateRoot<T>` | 预分配主键聚合根基类（`com.eagle.datajpa.base`）：结合 `eagle-id-generator-starter`（TSID / Snowflake）在构造时分配 ID，实现 `Persistable<Long>` 避免 `SELECT` 探测且工厂内可直接 `registerEvent()` |
| `AuditableEntity` | 轻量独立实体基类（`com.eagle.datajpa.base`）：含 `IDENTITY` 主键、审计字段与 `@Version`，**无**领域事件容器、**不**暴露 `@Setter`，适用于无需聚合根/事件的独立表或配置表 |
| `BaseEntity` | 聚合内子实体基类（`com.eagle.datajpa.base`）：含 `id`、审计字段与 `@Version`，无领域事件能力，允许 `@Setter` 由聚合根级联管理 |
| `JpaConfig` | `@EnableJpaAuditing` + 注册 `eagleHibernatePropertiesConfigurer` |
| `SecurityAuditorAutoConfiguration` | 仅当类路径存在 Spring Security `Authentication` 时自动注册 `AuditorAware<Long>`（提取 `EagleUser.getId()`，未登录回退 `0L`） |

业务代码用 Spring Data JPA 标准 API：`JpaRepository<T, ID>`、`@Query`、`@EntityGraph`、`Specification`、`Pageable` 等。

## 工作机制

1. `@EnableJpaAuditing` 自动启用——`BaseAggregateRoot / BaseEntity` 的
   `@CreatedBy / @CreatedDate / @LastModifiedBy / @LastModifiedDate` 字段自动填充
2. `eagleHibernatePropertiesConfigurer` BeanPostProcessor 在 EntityManagerFactory 初始化前注入：
    - `hibernate.jdbc.batch_size`
    - `hibernate.order_inserts` / `hibernate.order_updates`（仅在 `eagle.jpa.batch-size > 0` 时注入）
    - `hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS`
3. **已通过 `spring.jpa.properties.*` 显式设置的属性优先级更高**

## 最小示例

```java
// 实体（继承 BaseAggregateRoot 自动获得审计字段）
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order extends BaseAggregateRoot<Order> {
    private String orderNo;

    public static Order create(String orderNo) {
        Order o = new Order();
        o.orderNo = orderNo;
        return o;
    }
}
// 保存时 createBy / createTime 自动填充

// Repository
public interface OrderRepository extends JpaRepository<Order, Long>,
        JpaSpecificationExecutor<Order> {

    Optional<Order> findByOrderNo(String orderNo);

    @EntityGraph(attributePaths = {"items"})
    Optional<Order> findFullById(Long id);

    @Query("SELECT o.id AS id, o.orderNo AS orderNo, o.totalAmount AS totalAmount " +
            "FROM Order o WHERE o.status = :status")
    Page<OrderSummary> findSummaries(OrderStatus status, Pageable pageable);
}

// 投影（避免完整加载聚合根）
public interface OrderSummary {
    Long getId();

    String getOrderNo();

    BigDecimal getTotalAmount();
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.jpa.batch-size` | int | `100` | Hibernate JDBC 批量大小，0 禁用 |
| `eagle.jpa.order-inserts` | boolean | `true` | 重排批量 INSERT（仅 `batch-size > 0` 时生效） |
| `eagle.jpa.order-updates` | boolean | `true` | 重排批量 UPDATE（仅 `batch-size > 0` 时生效） |
| `eagle.jpa.slow-query-threshold-millis` | long | `2000` | 慢 SQL 阈值，0 禁用 |
| `eagle.jpa.show-sql` | boolean | `false` | 声明属性（`JpaConfig` 当前未将其映射到 `hibernate.show_sql`，请改用 `spring.jpa.show-sql`） |

JPA / Hibernate 标准配置走 `spring.jpa.*` 和 `spring.jpa.properties.hibernate.*`（优先级更高）。

## 常见错误

- ❌ 生产 `ddl-auto: update` → ✅ `validate`（详见 `04-data.md`）
- ❌ `open-in-view: true` → ✅ `false`
- ❌ 列表返回完整聚合根 → ✅ 投影接口
- ❌ 跨聚合 `@ManyToMany` → ✅ 存 ID 集合
- ❌ 未实现 SecurityContext 时审计字段为 null → ✅ 引入 Spring Security 时由 `SecurityAuditorAutoConfiguration` 注册的 `AuditorAware` 兜底返回 `0L`
- ❌ 实体加 `@Data / @Builder` → ✅ `@Getter` + 静态工厂方法
- ❌ 审计字段写 `createdAt / updatedAt` → ✅ 基类字段为 `createTime / updateTime / createBy / updateBy`

## 关联规则

- `.agents/rules/04-data.md`
