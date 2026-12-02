---
name: eagle-restclient
description: Use when implementing service-to-service HTTP clients in eagle-cloud projects — Spring RestClient / HTTP Service Interface (@HttpExchange), EagleRestServiceClientFactory (user header propagation), EagleOAuth2RestServiceClientFactory (OAuth2 client_credentials internal calls), and EagleResponseErrorHandler converting downstream errors to AppException
---

# eagle-restclient-starter — 同步 RestClient + @HttpExchange

## 何时使用

- 服务间同步 RPC：使用 Spring HTTP Service Interface（`@HttpExchange`）声明式客户端
- 内部服务间应用身份调用：使用 `EagleOAuth2RestServiceClientFactory.createLoadBalancedClient(type, serviceId, registrationId)`（OAuth2 `client_credentials`）
- 调用外部 HTTP API：使用自动配置后的 `RestClient.Builder`
- 需要自动透传当前用户 Token、语言和压测标记，或将下游 `ErrorResult` 自动转换为 `AppException` 体系

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-restclient-starter')
// 涉及内部服务间 OAuth2 client_credentials 调用时额外引入：
implementation 'org.springframework.boot:spring-boot-starter-security-oauth2-client'
```

无需 `@EnableFeignClients`。引入 starter 后，`RestClient.Builder`、`EagleRestServiceClientFactory`、`EagleRestClientCustomizer` 和 `PropagatingHeadersClientHttpRequestInterceptor` 自动生效；当类路径存在 `OAuth2Client` 相关类且配置了 `ClientRegistrationRepository` 与 `OAuth2AuthorizedClientService` 时，`EagleOAuth2RestClientAutoConfiguration` 自动注册 `EagleOAuth2RestServiceClientFactory`。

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

## 核心能力与组件

| 类 / 能力 | 默认行为 |
|---|---|
| `EagleRestServiceClientFactory` | 创建负载均衡或直连 HTTP Service Interface 代理（自动透传用户上下文 Header） |
| `EagleOAuth2RestServiceClientFactory` | 创建绑定 OAuth2 `client_credentials` 注册 ID 的内部服务代理，调用 `withoutAuthorization()` 剥离用户 `Authorization` 并注入/续期机器令牌（后台任务与定时任务同样可用） |
| `EagleOAuth2RestClientAutoConfiguration` | 自动装配 `EagleOAuth2RestServiceClientFactory`（令牌端点使用独立 `RestClient`，不走用户透传与递归拦截） |
| `EagleRestClientCustomizer` | 全局定制 `RestClient.Builder`（超时、缓冲、错码转换与 Header 透传） |
| `PropagatingHeadersClientHttpRequestInterceptor` | 从当前 Servlet 请求透传 `Authorization`、`Accept-Language`、`X-Request-Id` 等配置项，及 `X-Eagle-Gray: true` 压测标记 |
| `EagleResponseErrorHandler` | 下游 4xx / 5xx 转换为 `AppException` 子类，提取下游 `ErrorResult.message` |

## 声明式服务间调用

接口放在调用方服务的 `infrastructure/remote/` 包中（注意 Java `interface` 及其公开方法必须有中文 Javadoc）：

```java
/**
 * 库存服务声明式 HTTP 客户端。
 */
@HttpExchange("/api/v1/inventory")
public interface InventoryClient {

    /**
     * 查询指定商品库存。
     *
     * @param productId 商品 ID
     * @return 库存快照
     */
    @GetExchange("/{productId}/stock")
    StockResponse getStock(@PathVariable Long productId);

    /**
     * 锁定商品库存。
     *
     * @param request 锁库存请求
     */
    @PostExchange("/lock")
    void lockStock(@RequestBody LockStockRequest request);
}
```

### 1. 透传当前用户身份的调用（`EagleRestServiceClientFactory`）

```java
@Configuration(proxyBeanMethods = false)
class RemoteClientConfiguration {

    @Bean
    InventoryClient inventoryClient(EagleRestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(InventoryClient.class, "eagle-inventory-service");
    }
}
```

### 2. 服务间 `/internal/**` 机器凭据调用（`EagleOAuth2RestServiceClientFactory`）

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          system-internal:
            provider: eagle-auth
            client-id: eagle-auth-client
            client-secret: ${INTERNAL_CLIENT_SECRET}
            authorization-grant-type: client_credentials
            scope: internal.authz.read
        provider:
          eagle-auth:
            token-uri: http://eagle-auth-service:8081/oauth2/token
```

```java
@Configuration(proxyBeanMethods = false)
class InternalClientConfiguration {

    @Bean
    SystemAuthorizationClient systemAuthorizationClient(EagleOAuth2RestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(
                SystemAuthorizationClient.class, "eagle-system-service", "system-internal");
    }
}
```

## 外部 API 调用

```java
@Bean
RestClient wechatRestClient(RestClient.Builder builder) {
    return builder.clone()
            .baseUrl("https://api.weixin.qq.com")
            .defaultHeader("Accept", "application/json")
            .build();
}
```

公开接口或外部第三方场景中，如不希望透传用户 Header，可单独创建 `RestClient.builder()`，或声明自己的 `RestClientCustomizer` / `RestClient` Bean 覆盖。

## 错误转换

下游返回项目标准 `ErrorResult` 时自动提取 `message`：

| 下游 HTTP | 抛出异常 |
|---|---|
| 400 | `DomainException` |
| 404 | `NotFoundException` |
| 409 | `ConflictException` |
| 403 / 429 / 5xx / 其他 | `ServiceException` |

调用方通常无需捕获 HTTP 客户端异常，由全局异常处理器统一处理；有降级语义时在应用服务或 Port 适配器中按场景处理（例如 404 映射 `Optional.empty()`）。

## 常见场景建议

- 分页查询：HTTP Service Interface 不使用 `Pageable` 自动展开，显式声明 `page`、`size`、`sort` 参数。
- 文件上传：使用 `RestClient` + `MultipartBodyBuilder`。
- 流式下载：使用 `RestClient.exchange(...)` 自行处理响应流。
- 异步任务 / 定时任务：无入站 Servlet 请求时，内部服务调用使用 `EagleOAuth2RestServiceClientFactory` 获取机器令牌。

## 关联规则

- `.agents/rules/06-boot4.md` — HTTP Client 位置、错误处理与 `RestClient` 规范
- `.agents/rules/05-security.md` — 服务间 OAuth2 客户端凭据与令牌透传
