# eagle-restclient-starter — 同步 RestClient + @HttpExchange

## 何时使用

- 服务间同步 RPC：使用 Spring HTTP Service Interface 声明式客户端
- 调用外部 HTTP API：使用自动配置后的 `RestClient.Builder`
- 需要自动透传当前用户 Token、语言和压测标记
- 需要将下游 `ErrorResult` 自动转换为 `AppException` 体系
- 需要统一连接超时、读取超时、服务发现负载均衡

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-restclient-starter')
```

引入 starter 后，`RestClient.Builder`、`EagleRestServiceClientFactory`、`eagleHttpServiceProxyFactory`、`loadBalancedRestClientBuilder`（`defaultCandidate = false`，直接注入需加 `@Qualifier("loadBalancedRestClientBuilder")`）与全局 `RestClientCustomizer` 自动生效；当引入 `spring-boot-starter-security-oauth2-client` 并存在 `ClientRegistrationRepository` 与 `OAuth2AuthorizedClientService` 时，还会自动装配 `EagleOAuth2RestServiceClientFactory`。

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

## 核心能力

| 能力 | 默认行为 |
|---|---|
| Header 透传 | `PropagatingHeadersClientHttpRequestInterceptor` 从当前 Servlet 请求透传配置项；当 `SecurityContext` 中为服务机器令牌（`token_use=service`）时**自动不透传 `Authorization`**，也支持 `withoutAuthorization()` 显式剥离 |
| 压测标记 | `PressureTestContext` 标记存在时透传 `X-Eagle-Gray: true` |
| 错误转换 | 4xx / 5xx 转为项目 `AppException`，提取下游 `ErrorResult.message` |
| 服务发现与代理工厂 | `EagleRestServiceClientFactory` 提供 `createLoadBalancedClient` 与 `createClient(type)` / `createClient(type, baseUrl)` / `createClient(type, RestClient)` |
| 内部 OAuth2 客户端凭据 | `EagleOAuth2RestServiceClientFactory.createLoadBalancedClient(serviceType, serviceId, registrationId)` 绑定应用级 `client_credentials` 令牌并自动剥离入站用户 `Authorization` |
| 观测链路 | 复用 Spring Boot RestClient / Micrometer Observation 自动配置 |

## 声明式服务间调用

接口放在调用方服务的 `infrastructure/remote/` 包中：

```java
@HttpExchange("/api/v1/inventory")
public interface InventoryClient {

    @GetExchange("/{productId}/stock")
    StockResponse getStock(@PathVariable Long productId);

    @PostExchange("/lock")
    void lockStock(@RequestBody LockStockRequest request);

    @GetExchange("/items")
    Page<ItemResponse> findItems(@RequestParam int page,
                                 @RequestParam int size,
                                 @RequestParam String sort);
}
```

创建客户端 Bean：

```java
@Configuration(proxyBeanMethods = false)
class RemoteClientConfiguration {

    // 1) 普通服务间调用（透传当前用户上下文）
    @Bean
    InventoryClient inventoryClient(EagleRestServiceClientFactory factory) {
        return factory.createLoadBalancedClient(InventoryClient.class, "eagle-inventory-service");
    }

    // 2) 内部 /internal/** 服务间调用（需引入 spring-boot-starter-security-oauth2-client）
    //    要求 registrationId 配置 grant-type=client_credentials 且 client-secret 非空，
    //    会自动剥离入站 Authorization 并使用独立的无重定向 token 端点 RestClient
    @Bean
    AuthInternalClient authInternalClient(EagleOAuth2RestServiceClientFactory oauth2Factory) {
        return oauth2Factory.createLoadBalancedClient(
                AuthInternalClient.class, "eagle-auth-service", "system-to-auth");
    }
}
```

业务代码直接注入接口：

```java
@Service
@RequiredArgsConstructor
public class OrderApplicationService {

    private final InventoryClient inventoryClient;

    public void create(CreateOrderRequest request) {
        StockResponse stock = inventoryClient.getStock(request.productId());
        inventoryClient.lockStock(new LockStockRequest(request.productId(), request.quantity()));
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

公开接口或服务账号场景中，如不希望透传用户 Header，可单独创建 `RestClient.builder()`，
或声明自己的 `RestClientCustomizer` / `RestClient` Bean 覆盖。

## 错误转换

下游返回项目标准 `ErrorResult` 时自动提取 `message`：

| 下游 HTTP              | 抛出异常                |
|----------------------|---------------------|
| 400                  | `DomainException`   |
| 404                  | `NotFoundException` |
| 409                  | `ConflictException` |
| 403 / 429 / 5xx / 其他 | `ServiceException`  |

调用方通常无需捕获 HTTP 客户端异常，由全局异常处理器统一处理。

## 常见场景建议

- 分页查询：HTTP Service Interface 暂不使用 `Pageable` 自动展开，显式声明 `page`、`size`、`sort` 参数。
- 文件上传：使用 `RestClient` + `MultipartBodyBuilder`，不要塞进通用 RPC 接口。
- 流式下载：使用 `RestClient.exchange(...)` 自行处理响应流。
- 异步任务 / 定时任务：没有入站 Servlet 请求时不会透传用户 Token，后台任务调用内部接口推荐使用 `EagleOAuth2RestServiceClientFactory`（OAuth2 `client_credentials`）。
- 直接注入 `loadBalancedRestClientBuilder`：该 Bean 声明了 `defaultCandidate = false`，直接注入须加 `@Qualifier("loadBalancedRestClientBuilder")`。
- 本地事务负责本地状态变更，跨服务通过领域事件和消息队列实现最终一致性。
- 降级策略：失败默认上抛，降级由调用方应用服务按业务语义处理。

## 关联规则

- `.agents/rules/06-boot4.md` — HTTP Client 位置 / 错误处理 / `RestClient`
- `.agents/rules/05-security.md` — JWT 透传与内部客户端凭据
