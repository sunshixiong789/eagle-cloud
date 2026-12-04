# 核心约定

最高优先级。只记录**模型默认会做错**的项目决策；通用代码质量（缩进、大小写、Conventional Commits）按默认能力执行。

规则写的是**应然**。凡与存量代码冲突处已标注违例数——**新代码按规则写，不要为达标批量改存量**。

## 不确定时先求证，不要凭记忆写

本仓库是 Spring Boot 4 / Jackson 3 / Hibernate 7 / Java 25，主流语料以 Boot 3 / Jackson 2 为主；
Eagle 自有 API（`DistributedLock` / `CacheProtectionUtil` / `AbstractAmqpListener` / `LogMask` …）
的签名更是没有任何语料。**凭直觉写出来的 API 大概率不存在。**

- 用到任何 Eagle 专有类 → 先 `grep` 一处已有调用，照着写
- 用到版本敏感 API（Security DSL、Jackson、Hibernate）→ 先读仓库里的同类实现
- 查不到又必须用 → 在回答里明说"未在仓库中找到该 API，以下为推测写法"，**不要**默默编一个

宁可多读一个文件，也不要产出一个编译不过、或编译通过但语义错误的调用。

## 回答语言

对话、PR / commit 正文、文档正文 → **简体中文**；代码、命令、路径、技术名词（`Spring Modulith`、`@ApplicationModule`）保留英文；用户用英文提问时仍使用简体中文回答。

## 配置注入：禁止 `@Value`

```java
// ❌ 禁（已清零，由 ArchUnit 门禁拦截）
@Value("${eagle.payment.gateway-url}") private String url;

// ✅ @ConfigurationProperties，Properties 类放 infrastructure/config/ 或与四层平级的 {module}/config/（如 auth: core/config，见 07-checklist.md）
@Data @Validated @ConfigurationProperties(prefix = "eagle.payment")
public class PaymentProperties {
    @NotBlank private String gatewayUrl;
    private Duration timeout = Duration.ofSeconds(5);   // 用 Duration/DataSize，不用 long
}
```

- 前缀统一 `eagle.{feature}`，字段必须有合理默认值
- 在 `@AutoConfiguration` 上 `@EnableConfigurationProperties(XxxProperties.class)`，不用 `@ConfigurationPropertiesScan`
- 加 `@Validated` + Bean Validation 实现启动期 fail-fast
- 唯一例外：`@Value("classpath:xxx")` 注入 `Resource`（优先 `ResourceLoader`）

## Lombok（按角色区分）

| 角色 | 注解 | 约束 |
|---|---|---|
| 聚合根 | `@Getter @NoArgsConstructor` | 静态工厂创建，业务方法改状态，**无 setter**，**禁 `@Builder`** |
| 子实体 | `@Getter @Setter @NoArgsConstructor` | 由聚合根级联管理 |
| Service / Controller | `@RequiredArgsConstructor` | 构造器注入 |
| DTO / 值对象 | **不用 Lombok** | 一律 `record`，见 `01-java25.md` |

**JPA 实体禁止 `@Data` 和 `@Builder`。**

例外：`AbstractAmqpListener` / `AbstractDlqListener` 子类**禁用 `@RequiredArgsConstructor`** —— 基类是构造器注入，Lombok 生成的构造器不会调用带参 `super`，必须手写构造器显式 `super(amqpProperties)`。

## 空安全

- 新增 Java 包在自己的 `package-info.java` 声明 JSpecify `@NullMarked`。父包的标注范围到该包为止，子包需独立声明。
- `@NullMarked` 作用域内所有类型使用默认非空，**禁止**冗余标注 `org.jspecify.annotations.NonNull`（含重写 `OncePerRequestFilter#doFilterInternal` 等父类方法参数）；仅在非 `@NullMarked` 作用域，或对泛型类型变量做非空投影（`@NonNull T`）时使用 `@NonNull`。
- 用 JSpecify `@Nullable` 表达契约允许的空值，区分容器可空与元素可空，例如 `@Nullable List<String>` 和 `List<@Nullable String>`。
- Gradle 的 `compileJava` 在已标注的生产代码中用 NullAway 校验这些契约。框架注入、反序列化和存量接口按照真实契约标注，外部输入在边界验证。

## 时间与金额精度

- **时间**：涉及过期、冻结、冷却、重试窗口的业务判断须注入 `java.time.Clock`（禁止在领域或应用服务中散落 `LocalDateTime.now()`）；数据库审计字段沿用 `BaseEntity` 的 `LocalDateTime`，跨系统时间戳优先 `Instant` / ISO 8601。
- **金额**：统一用 `BigDecimal`，**禁止** `new BigDecimal(double)`（用 `String` 构造或 `BigDecimal.valueOf`）；除法必须显式指定 `RoundingMode`；数值判等用 `compareTo(...) == 0`，**禁止** `equals()`。

## DDD 命名（只列非显然项）

| 组件 | 规则 | 示例 |
|---|---|---|
| 子实体 | `{Name}Entity` | `OrderItemEntity` |
| 应用服务 | `{Name}ApplicationService` | `OrderApplicationService` |
| 领域服务 | 接口 `{Name}Service` 在 `domain/service/`，实现 `{Name}ServiceImpl` 在 `infrastructure/` | `PricingService` |
| Port / Adapter | `{Name}Port` / `{Name}QueryPort` → `{Name}Adapter` | `InventoryQueryPort` |
| 投影接口 | `{Name}Summary` / `{Name}View` | `OrderSummary` |
| Mapper | `{Name}Mapper`（纯 Java `@Component`） | `OrderMapper` |
| 错误码 | `{Domain}ErrorCode` | `OrderErrorCode` |
| 领域事件 | `{聚合根}{动作}Event`，动作过去时 | `OrderPaidEvent` |
| Named Interface | 小写短名 | `"port"` / `"event"` |

## 接口注释（Javadoc）

- 生产代码中的所有 Java `interface` 声明及其公开/包级方法**必须编写中文 Javadoc**（接口内 `private` 辅助方法除外），覆盖 Port、Repository、Query、领域服务接口、投影接口和 Starter 扩展点等。
- 注释内容聚焦契约职责、参数/返回值语义、空值/异常/降级边界及调用方责任，避免无意义复述方法名。
- 该约束已接入 `config/checkstyle/checkstyle.xml`（`interfaceJavadoc` / `interfaceMethodJavadoc`），由 `./gradlew checkstyleMain` 在构建期自动拦截。

## 测试

现状：`@Nested` 85 文件、`@DisplayName` 139、`MockitoExtension` 63、AssertJ 32、`@SpringBootTest` 仅 3 —— **以纯单元测试为主**，保持这个比例。

```java
@ExtendWith(MockitoExtension.class)
@DisplayName("订单应用服务")
class OrderApplicationServiceTest {

    @Nested
    @DisplayName("创建订单")
    class Create {
        @Test
        @DisplayName("库存不足时抛 DomainException")
        void shouldThrowWhenStockInsufficient() { /* AAA */ }
    }
}
```

- 方法名 `should{行为}When{前提}`，配 `@DisplayName` 写中文
- 断言用 AssertJ `assertThat`，不用 JUnit 原生 `assertEquals`
- **不连真实 DB / Redis / RabbitMQ / Consul / 网络**；starter 自动配置用 `ApplicationContextRunner`
- 需要真实基础设施的集成/冒烟测试放入显式测试套件（如 `:eagle-services:eagle-smoke-test:smokeTest`），不进入默认 `test` / `check`
- 禁止：测试间依赖执行顺序、用 `Thread.sleep()` 等异步结果（用 Awaitility）

### 高风险变更的验收

| 改动 | 至少验证的失败或边界场景 |
|---|---|
| MQ 消费、幂等写入 | 同一事件或业务键实际执行两次，持久化写入与副作用各发生一次。涉及重投递时再验证首次失败后的重试结果。 |
| 跨服务写入、重试和补偿 | 模拟下游已经接受写入但调用方超时，验证用同一幂等键恢复时的最终状态，或验证失败交由既定补偿路径处理。 |
| API、集成事件或持久化契约 | 用变更前固定的 payload 或数据样例运行新代码，验证必需字段、缺省值及错误码；涉及滚动升级时覆盖实际存在的新旧版本交叉组合。 |
| 过期、冻结和重试窗口 | 注入 `Clock` 或显式传入业务时间，用固定时钟或固定时间值验证临界点前后及恰好命中的行为。 |

PR 自测记录具体场景、命令及结果。涉及真实基础设施的断言进入显式集成或冒烟测试。

### CI 覆盖率、契约与配置门禁

- **JaCoCo 覆盖率门槛**（`eagle.java-conventions`）：各模块均设有指令覆盖率基线，且 `*.domain.model` 包要求 **≥ 60% 分支覆盖率**；修改领域模型分支或公共逻辑后应补齐单测并跑通 `jacocoTestCoverageVerification`。
- **集成事件契约同步**：修改跨服务集成事件字段后，须执行 `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` 同步 `docs/contracts/*.json`，并跑通 auth / system 两侧 `IntegrationEventContractTest`。
- **Profile 配置基线**：修改 `application*.yml` 安全或 JPA 配置后，须跑通 `ProfileConfigurationTest`。
- **CI 完整命令**：`./gradlew build jacocoTestCoverageVerification stageBootJar` 与 `./gradlew :eagle-services:eagle-smoke-test:smokeTest`。

| 变更类型 | 必跑 |
|---|---|
| 普通变更 | `./gradlew :eagle-services:{svc}:test` |
| Modulith 边界 / Named Interface | `./gradlew :eagle-services:{svc}:test --tests "*ModulithArchitectureTest"` |
| 公共 starter / BOM / Gradle / 跨模块契约 | `./gradlew build jacocoTestCoverageVerification` |

真实模块路径见 `settings.gradle`：`eagle-services:eagle-system-service`、`eagle-auth-service`、`eagle-gateway-service`。

## 依赖

- 版本号集中在 `eagle-bom`，业务模块与 starter **不写版本号**
- 新增第三方依赖先进 BOM 再引用
- **禁止业务 PR 夹带依赖升级**（独立 PR + 独立评审）
- starter 依赖范围：核心用 `api`，可选用 `compileOnly`（配 `@ConditionalOnClass`）
- **禁止**业务模块自行集成 Redisson / RabbitMQ Client —— 收敛到对应 starter（MinIO SDK 例外：已随 `eagle-oss-minio-starter` 移除，仅收敛在 `eagle-system-service` 的 `system.file` 模块内，版本由 `eagle-bom` 统一管理）
- 已启用的 Starter 以 `settings.gradle` 为准。已移除的模块见 [Starter 集中索引](../../docs/EagleStarter集中索引.md#已移除不要再引用)。

## Git

- **验收后自动本地提交**：单个功能模块或独立任务完成并通过全部验收（编译、Checkstyle、单测）后，自动仅暂存本次任务相关文件并本地 `git commit`（不自动 `git push`，不混入用户原有未提交改动或敏感文件）；验收未通过或用户声明暂不提交时不提交。
- 主干 `master`，功能分支短生命周期（`feature/` `fix/` `chore/`）
- 带 scope 的 Conventional Commits，scope 用模块 / starter / 领域名
- 业务变更、格式化、重命名、依赖升级**不混在同一 commit**
- 共享分支禁止 rebase 和 `push --force`（个人分支用 `--force-with-lease`）

## 禁止清单

- 静默吞掉 `Exception` / `Throwable`
- 提交注释掉的代码、无说明的 TODO、调试输出
- `BeanUtils.copyProperties` 等反射式拷贝
- 提交密钥、令牌、本地端点、构建产物、IDE 私有配置
