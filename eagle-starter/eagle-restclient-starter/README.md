# eagle-restclient-starter

基于 Spring `RestClient` 与 HTTP Service Interface (`@HttpExchange`) 的 **同步阻塞** 远程调用 starter，
替代 OpenFeign。适用于 servlet web 服务、批处理、命令行任务等所有 **非反应式** 调用场景。

> WebFlux 服务使用 Spring `WebClient`，避免阻塞事件循环。

模块提供：服务发现 LoadBalancer、声明式 HTTP 接口、入站 Header 自动透传、
统一错误转换、超时配置和 Spring Boot 观测链路集成。

## 模块能力

| 组件 | 说明 |
|---|---|
| `PropagatingHeadersClientHttpRequestInterceptor` | 透传 `Authorization`、`Accept-Language`、请求 ID、压测标记（servlet 入站环境；机器令牌 `token_use=service` 时自动跳过 `Authorization` 透传，并提供 `withoutAuthorization()`） |
| `EagleResponseErrorHandler` | 将下游 HTTP 错误转换为项目异常体系 |
| `EagleRestClientCustomizer` | 为所有自动配置的 `RestClient.Builder` 注入超时、拦截器、错误处理 |
| `EagleRestServiceClientFactory` | 创建 Spring HTTP Service Interface 同步代理（`createLoadBalancedClient` / `createClient` 重载） |
| `EagleOAuth2RestServiceClientFactory` | 当存在 `OAuth2ClientAutoConfiguration` 与 `ClientRegistrationRepository` / `OAuth2AuthorizedClientService` 时由 `EagleOAuth2RestClientAutoConfiguration` 自动装配，绑定 `client_credentials` 应用令牌（要求 `clientSecret` 非空）并剥离入站 `Authorization` |

auth 与 system 的内部 HTTP 接口使用 `EagleOAuth2RestServiceClientFactory.createLoadBalancedClient(type, serviceId, registrationId)`。服务应用引入 `spring-boot-starter-security-oauth2-client`，按调用方向配置 Spring OAuth2 Client 注册（token 端点使用独立的 `HttpRedirects.DONT_FOLLOW` + `OAuth2ErrorResponseErrorHandler` 客户端）。机器客户端以应用身份获取并复用令牌，后台任务也能调用；目标服务验证受众与操作 scope。另外，自动配置的 `loadBalancedRestClientBuilder` 带有 `defaultCandidate = false`，直接注入需使用 `@Qualifier("loadBalancedRestClientBuilder")`。

## 依赖关系

```text
eagle-restclient-starter
├── eagle-common-starter              ← 提供 HttpClientProperties
├── spring-boot-restclient
├── spring-cloud-starter-loadbalancer
├── spring-web                        ← 不再拖 Tomcat / Spring MVC
├── jakarta.servlet-api               ← compileOnly，运行时由 servlet 服务自身提供
├── jackson-databind                  ← compileOnly，运行时由消费方提供
├── spring-security-oauth2-client     ← compileOnly，按需引入激活 EagleOAuth2RestClientAutoConfiguration
└── spring-security-oauth2-resource-server ← compileOnly，按需识别服务令牌
```

## 快速开始

```gradle
dependencies {
    implementation project(':eagle-starter:eagle-restclient-starter')
}
```

```java
@HttpExchange("/api/v1/inventory")
public interface InventoryClient {

    @GetExchange("/{productId}/stock")
    StockResponse getStock(@PathVariable Long productId);

    @PostExchange("/lock")
    void lockStock(@RequestBody LockStockRequest request);
}
```

```java
@Configuration(proxyBeanMethods = false)
class RemoteClientConfiguration {

    @Bean
    InventoryClient inventoryClient(EagleRestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(InventoryClient.class, "eagle-inventory-service");
    }
}
```

## 配置项

RestClient 使用 `eagle.http-client.*` 配置。

```yaml
eagle:
  http-client:
    connect-timeout: 2s
    read-timeout: 5s
    error-handler-enabled: true
    buffer-content: true
    pressure-test-header-enabled: true
    propagated-headers:
      - Authorization
      - Accept-Language
      - X-Request-Id
      - X-Correlation-Id
```

| 配置项                                              | 类型             | 默认值      | 说明                    |
|--------------------------------------------------|----------------|----------|-----------------------|
| `eagle.http-client.connect-timeout`              | `Duration`     | `2s`     | TCP 连接建立超时            |
| `eagle.http-client.read-timeout`                 | `Duration`     | `5s`     | 响应读取超时                |
| `eagle.http-client.error-handler-enabled`        | `boolean`      | `true`   | 是否启用统一错误转换            |
| `eagle.http-client.buffer-content`               | `boolean`      | `true`   | 是否缓冲响应体，便于错误处理和日志重复读取 |
| `eagle.http-client.pressure-test-header-enabled` | `boolean`      | `true`   | 是否透传压测标记              |
| `eagle.http-client.propagated-headers`           | `List<String>` | 见上方 YAML | 从入站请求自动透传的 Header     |

## 错误处理

异常映射：

| HTTP 状态              | 异常                  |
|----------------------|---------------------|
| 400                  | `DomainException`   |
| 404                  | `NotFoundException` |
| 409                  | `ConflictException` |
| 403 / 429 / 5xx / 其他 | `ServiceException`  |

## 使用约束

- 远程客户端接口放在调用方 `infrastructure/remote/` 包
- 客户端接口只描述 HTTP 契约，不加 `@Transactional`
- 不在客户端接口中做 fallback 默认实现；降级由应用服务按业务语义处理
- 事务内远程调用需明确一致性模型：不要在 `@Transactional` 里调远程；跨服务走本地事务 + AMQP 集成事件 + 消费方幂等
