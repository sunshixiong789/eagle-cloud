# 响应式与网关边界（WebFlux / Gateway）

本文件约束全仓中**唯二采用响应式技术栈**的位置，防止把 Servlet / JPA 惯例误写进非阻塞链路：

- **适用范围**：`eagle-gateway-service`（`spring-cloud-starter-gateway-server-webflux`），以及公共 starter 中基于 WebFlux / Reactor 的响应式组件（如 `ReactiveGlobalExceptionHandler`）。

---

## 一、网关职责与隔离红线

网关只负责路由转发、限流（`RedisRateLimiter`）、CORS、链路追踪、统一异常包装与协议适配，**业务零侵入**。

- **禁止**在 `eagle-gateway-service` 中 import 任何业务服务包（`com.eagle.auth.*`、`com.eagle.system.*`）—— 由 `ArchitectureBoundaryTest` 在测试期静态拦截。
- **禁止**在网关实现业务领域判断或直接连业务数据库；网关与下游服务的唯一交互通道是路由配置、HTTP 请求/响应及透传的 JWT / Trace 上下文。

---

## 二、非阻塞红线（绝对禁止混用阻塞 API）

Netty EventLoop 线程极少，一次阻塞调用就会卡死整台网关的请求吞吐。

| 禁止项 | 替代写法 | 说明 |
|---|---|---|
| `.block()` / `.blockFirst()` / `.blockLast()` | `flatMap` / `switchIfEmpty` 链式组合 | 由 `ArchitectureBoundaryTest` 扫描拦截 |
| `jakarta.servlet.*` / `org.springframework.web.servlet.*` | `org.springframework.http.server.reactive.*` / `ServerWebExchange` | 禁止引入 Servlet API（`ArchitectureBoundaryTest` 拦截） |
| `SecurityUtils.getCurrentUser()` | 从 `ServerWebExchange` / `ReactiveSecurityContextHolder` 获取 | `SecurityUtils` 基于阻塞 Servlet/ThreadLocal 契约 |
| `RestClient` / `RestTemplate` | `org.springframework.web.reactive.function.client.WebClient` | 网关及 WebFlux 链路禁止同步 HTTP 客户端 |
| `Thread.sleep()` / 同步 JDBC / JPA | `Mono.delay(...)` / 响应式 Redis | 不得在 EventLoop 上做阻塞 IO |

---

## 三、Filter 与异常处理顺序约定

新增或调整 `GlobalFilter` / `WebExceptionHandler` 前，必须对照现有顺序，避免静默遮蔽：

| 组件 | 顺序（`Ordered`） | 职责 |
|---|---|---|
| `RequestEnrichmentGlobalFilter` | `Ordered.HIGHEST_PRECEDENCE` | 注入/补齐请求上下文写入 exchange attribute，供后续 Filter 与 `WebExceptionHandler` 复用 |
| `InternalPathBlockingGlobalFilter` | `Ordered.HIGHEST_PRECEDENCE + 10` | 拦截外部访问 `/internal/**` 机器接口 |
| `OpenApiServersRewriteFilter` | `-1` | 聚合文档路由时重写下游 OpenAPI `servers` 字段 |
| `RequestLoggingGlobalFilter` | `Ordered.LOWEST_PRECEDENCE - 100` | 汇总记录请求耗时与响应状态 |
| `GatewayWebExceptionHandler` | `@Order(Ordered.HIGHEST_PRECEDENCE)` | 排在 `ReactiveGlobalExceptionHandler` 之前；**历史教训**：设为 `-2` 会被后者静默遮蔽 |

> 修改或新增 `WebExceptionHandler` 时，必须实测验证异常确实落入目标处理器，而不是被更高优先级的默认处理器吞掉或改写状态码。

---

## 四、网关配置陷阱

1. **Redis Reactive 健康检查陷阱**：`spring-boot-starter-data-redis-reactive` 只要在 classpath 上，未显式配置连接信息就会默认连 `localhost:6379`，在容器环境中会导致 `/actuator/health` 变为 `DOWN`，进而让 Consul 将 `gateway-server` 标为 critical。`application.yml` 必须显式绑定 `spring.data.redis.*`（由 Consul KV 或环境变量注入）。
2. **Consul KV 应用名**：网关的 `spring.application.name` 是 **`gateway-server`**（不是 Docker/Compose 服务名 `gateway`），KV 路径为 `config/gateway-server,<profile>/data`。
3. **LoadBalancer 缓存 TTL**：`spring.cloud.loadbalancer.cache.ttl` 显式缩短为 `5s`（默认 35s），防止网关早于下游启动时长时间缓存空实例列表返回 503。

---

## 五、响应式测试规范

- 使用 `reactor.test.StepVerifier`、`WebTestClient`、`MockServerWebExchange` 验证过滤链、限流、CORS 与异常处理器。
- 禁止使用 `MockMvc`；禁止在生产或测试代码里靠 `.block()` 绕过响应式断言（统一用 `StepVerifier.create(...).expectNext(...).verifyComplete()`）。
