# eagle-data-jpa-starter — JPA Auditing 自动填充 + Hibernate 批量/慢 SQL 优化

## 何时使用

- 业务模块使用 JPA / Hibernate
- 自动填充审计字段（`createBy / updateBy / createTime / updateTime`），从 `EagleUser` 取当前用户 ID
- 类型安全配置 Hibernate 批量写入和慢 SQL 阈值

## 何时不要使用

- 模块无关系型数据库持久化需求（纯 Redis / ES / MQ 模块）

## 依赖与启用

```gradle
implementation 'com.eagle:eagle-data-jpa-starter'
```

```yaml
spring.datasource:
  url: ${DB_URL:jdbc:postgresql://localhost:5432/eagle}
  username: ${DB_USER:postgres}
  password: ${DB_PASSWORD:}

spring.jpa:
  hibernate.ddl-auto: validate         # 生产 validate；开发 none
  open-in-view: false

eagle.jpa:
  batch-size: 100
  order-inserts: true
  order-updates: true
  slow-query-threshold-millis: 2000
  show-sql: false
```

## 核心 API

| 类 | 用途 |
|---|---|
| `BaseAggregateRoot<T>` | `com.eagle.datajpa.base`：聚合根基类（`IDENTITY` 主键 `id` + `createBy/updateBy/createTime/updateTime` + `@Version` + `registerEvent()`，无 public setter，无 `deleted` 字段） |
| `AssignedIdAggregateRoot<T>` | `com.eagle.datajpa.base`：预分配主键聚合根基类（配合 `eagle-id-generator-starter` 在构造时赋值 `id` 并实现 `Persistable<Long>`，无 public setter，创建时即可注册带 ID 领域事件；对外 JSON 长整型 ID 注意转 String 防精度丢失） |
| `AuditableEntity` | `com.eagle.datajpa.base`：轻量独立实体基类（`IDENTITY` 主键 + 审计字段 + `@Version`，无领域事件能力且无 public setter，适用于不需要发事件的独立配置/元数据/日志表） |
| `BaseEntity` | `com.eagle.datajpa.base`：聚合内子实体基类（同上但无领域事件能力，允许 `@Getter @Setter`，由聚合根级联管理） |
| `TenantBaseAggregateRoot<T>` / `TenantAuditableEntity` / `TenantBaseEntity` | `com.eagle.datajpa.base`：在对应基类基础上内置 Hibernate 7 `@TenantId`（`tenant_id varchar(64)`）与 `TenantEntityGuard` `@PrePersist` fail-closed 保护；不暴露 `public setTenantId` |
| `JpaConfig` | `@EnableJpaAuditing` + 自动配置 Hibernate 批量与慢 SQL 属性 |
| `SecurityAuditorAutoConfiguration` | `AuditorAware<Long>` 自动注册：从 `SecurityContextHolder` 提取 `EagleUser.getId()`，未登录回退 `0L` |
| `JpaProperties` | 绑定 `eagle.jpa.*`（`batchSize`、`orderInserts`、`orderUpdates`、`slowQueryThresholdMillis`、`showSql`） |

业务代码用 Spring Data JPA 标准 API：`JpaRepository<T, ID>`、`@Query`、`@EntityGraph`、`Specification`、`Pageable` 等。

平台跨租户初始化或角色归属校验使用 `JpaTenantScope.call(tenantId, action)`，在回调内开启独立事务，使 Hibernate 会话与实体写入都使用同一目标租户。单租户模式下普通业务事务仍绑定默认租户。

## 工作机制

1. `@EnableJpaAuditing` 自动启用——`BaseAggregateRoot / BaseEntity` 的
   `@CreatedBy / @CreatedDate / @LastModifiedBy / @LastModifiedDate` 字段自动填充
2. `eagleHibernatePropertiesConfigurer` BeanPostProcessor 在 EntityManagerFactory 初始化前注入：
    - `hibernate.jdbc.batch_size`
    - `hibernate.order_inserts` / `hibernate.order_updates`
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

/**
 * 订单仓储接口（所有生产接口及方法必须编写中文 Javadoc）。
 */
public interface OrderRepository extends JpaRepository<Order, Long>,
        JpaSpecificationExecutor<Order> {

    /**
     * 按订单号查询订单聚合根。
     *
     * @param orderNo 业务订单号
     * @return 订单聚合根
     */
    Optional<Order> findByOrderNo(String orderNo);

    /**
     * 按 ID 加载完整订单及其明细行。
     *
     * @param id 订单 ID
     * @return 含明细的订单聚合根
     */
    @EntityGraph(attributePaths = {"items"})
    Optional<Order> findFullById(Long id);

    /**
     * 分页查询订单列表投影。
     *
     * @param status   订单状态
     * @param pageable 分页参数
     * @return 订单摘要分页结果
     */
    @Query("SELECT o.id AS id, o.orderNo AS orderNo, o.totalAmount AS totalAmount " +
            "FROM Order o WHERE o.status = :status")
    Page<OrderSummary> findSummaries(OrderStatus status, Pageable pageable);
}

/**
 * 订单列表只读投影（避免完整加载聚合根）。
 */
public interface OrderSummary {

    /** 订单 ID。 */
    Long getId();

    /** 业务订单号。 */
    String getOrderNo();

    /** 订单总金额。 */
    BigDecimal getTotalAmount();
}
```

## 配置项

| key                                     | 类型      | 默认      | 说明                       |
|-----------------------------------------|---------|---------|--------------------------|
| `eagle.jpa.batch-size`                  | int     | `100`   | Hibernate JDBC 批量大小，0 禁用 |
| `eagle.jpa.order-inserts`               | boolean | `true`  | 重排批量 INSERT              |
| `eagle.jpa.order-updates`               | boolean | `true`  | 重排批量 UPDATE              |
| `eagle.jpa.slow-query-threshold-millis` | long    | `2000`  | 慢 SQL 阈值，0 禁用            |
| `eagle.jpa.show-sql`                    | boolean | `false` | 控制台输出 SQL（生产 false）      |

JPA / Hibernate 标准配置走 `spring.jpa.*` 和 `spring.jpa.properties.hibernate.*`（优先级更高）。

## 常见错误

- ❌ 生产 `ddl-auto: update` → ✅ `validate`（详见 `references/conventions.md`）
- ❌ `open-in-view: true` → ✅ `false`
- ❌ 列表返回完整聚合根 → ✅ 投影接口
- ❌ 跨聚合 `@ManyToMany` → ✅ 存 ID 集合
- ❌ 未实现 SecurityContext 时审计字段为 null → ✅ AuditorAware 兜底返回 `0L`，业务请求需完善 `EagleUser` 注入
- ❌ 实体加 `@Data / @Builder` → ✅ `@Getter` + 静态工厂方法

## 关联参考

- `references/conventions.md` — JPA、无物理外键、索引命名、事务与 Flyway 迁移红线
