# eagle-starter 开发规则

本目录包含 15 个现役可复用 Spring Boot Starter（清单以根 `settings.gradle` 为准）。开发或修改 Starter 前请按需读取 `../.agents/rules/06-boot4.md` 与 `../.agents/skills/eagle-cloud/SKILL.md`。

## Starter 设计与装配红线

- **严禁包含业务领域名词**：Starter 只封装基础设施与横切能力，不引入业务服务包或业务概念。
- **自动装配**：使用 `@AutoConfiguration` 注册到 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`；**不设 `eagle.xxx.enabled` 总开关**，引入依赖即生效（条件注解只用于选择实现，如 `@ConditionalOnClass` / `@ConditionalOnMissingBean`）。
- **配置绑定**：统一使用 `@ConfigurationProperties` + `@Validated` 并在 `@AutoConfiguration` 上显式 `@EnableConfigurationProperties(...)`（禁用 `@ConfigurationPropertiesScan` 与 `@Value("${...")`）。
- **工具类与 Bean 注册**：跨根包扫描不到 `@Component`，Starter 内的工具/助手 Bean 必须在 `@AutoConfiguration` 中显式 `@Bean` 注册。
- **依赖范围与版本**：第三方版本全部由 `eagle-bom` 管理，Starter `build.gradle` 不写版本号；核心传递依赖用 `api`，可选依赖用 `compileOnly` 配 `@ConditionalOnClass`。
- **空安全与 Javadoc**：生产包声明 JSpecify `@NullMarked`，所有生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc（由 `checkstyleMain` 强制校验）。

## 测试与验证命令

- 自动装配优先使用 `ApplicationContextRunner` 进行离线测试，不依赖真实中间件。
- 变更 Starter 后须跑完整构建与覆盖率门禁：

```bash
./gradlew build jacocoTestCoverageVerification
```
