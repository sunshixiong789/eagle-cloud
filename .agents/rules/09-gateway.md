# 网关边界与 Gateway WebMVC

本文件约束 `eagle-gateway-service`（基于 **Spring Cloud Gateway Server WebMVC** + Servlet + Java 25 虚拟线程），防止引入业务耦合或已经移除的 WebFlux / Reactor 写法。

---

## 一、网关职责与隔离红线

网关只负责路由转发、CORS、链路追踪、请求增强、统一异常包装与 OpenAPI 文档聚合，**业务零侵入**。

- **禁止**在 `eagle-gateway-service` 中 import 任何业务服务包（`com.eagle.auth.*`、`com.eagle.system.*`）—— 由 `ArchitectureBoundaryTest` 在测试期静态拦截。
- **禁止**在网关实现业务领域判断或直接连业务数据库；网关与下游服务的唯一交互通道是路由配置、HTTP 请求/响应及透传的 JWT / Trace 上下文。
- **禁止**回流 WebFlux / Reactor 依赖（`org.springframework.web.reactive.*`、`org.springframework.web.server.*`、`reactor.core.publisher.*`、`GlobalFilter`）—— 由 `ArchitectureBoundaryTest` 扫描拦截。

---

## 二、Filter 与异常处理顺序约定

Servlet `Ordered.HIGHEST_PRECEDENCE` 为 `Integer.MIN_VALUE`，**严禁**对它做减法（会整数溢出变成正数），顺序必须从 `HIGHEST_PRECEDENCE` 向正方向递增：

| 组件 | 顺序（`Ordered`） | 职责 |
|---|---|---|
| `RequestIdMdcFilter`（common-starter） | `Ordered.HIGHEST_PRECEDENCE` | 解析或生成 `X-Request-Id` 写入 MDC 与响应头 |
| `CorsFilter`（`GatewayCorsConfig`） | `Ordered.HIGHEST_PRECEDENCE + 1` | 单点处理全路径 CORS；`prod`/`staging` 禁止 `*` + `allowCredentials=true` |
| `RequestEnrichmentFilter` | `Ordered.HIGHEST_PRECEDENCE + 5` | 注入 `X-Request-Id` / `X-Real-IP` 请求头，并保证响应头 `X-Request-Id` 单值覆盖 |
| `InternalPathBlockingFilter` | `Ordered.HIGHEST_PRECEDENCE + 10` | 拦截含 `/internal/` 的外部访问返回 403；放行请求剥离 `X-Internal-Token` |
| `PressureTestFilter`（common-starter） | `Ordered.HIGHEST_PRECEDENCE + 20` | 透传全链路压测标记 |
| `RequestLoggingFilter` | `Ordered.HIGHEST_PRECEDENCE + 30` | 汇总记录请求耗时、状态码与 `traceId` |
| `GatewayExceptionHandler` | `@Order(Ordered.HIGHEST_PRECEDENCE)` | 排在 `GlobalExceptionHandler` 之前，将代理超时/断连映射为 504 / 503 / 502 |

> 修改或新增 `Filter` / `@RestControllerAdvice` 时，必须核对 `@Order` 优先级，防止响应头重复或异常被通用处理器吞成 500。

---

## 三、Gateway WebMVC 配置约定

1. **属性前缀**：使用 `spring.cloud.gateway.server.webmvc.*`（不是 `webflux`）。
   - `trusted-proxies`：匹配可信代理的 Java 正则，未配置时 `XForwardedHeadersFilter` 不会向下游注入 `X-Forwarded-*` 头。
   - `x-forwarded-request-headers-filter.*`：显式保持 `enabled: true` 及各 `*-append: true`。
   - `routes`：Gateway WebMVC **不提供** WebFlux 式的 `discovery.locator` 自动路由，新增业务服务须在 `routes` 中显式声明（`lb://<serviceId>`），更具体的路径写在兜底前缀路由之前。
2. **下游代理超时**：使用 Spring Boot 标准 HTTP 客户端配置 `spring.http.clients.connect-timeout` / `read-timeout`（作用于 WebMVC Gateway 使用的 `RestClient`），不存在 `webmvc.httpclient.*` 键。
3. **WebSocket 代理**：类路径保留 `spring-boot-starter-websocket` 后，`lb://system` 路由会自动识别 `Upgrade: websocket` 请求并透明代理升级，无需写 `lb:ws://`。
4. **Consul KV 与 LoadBalancer TTL**：
   - 网关 `spring.application.name` 是 **`gateway-server`**（不是容器名 `gateway`），KV 路径为 `config/gateway-server,<profile>/data`。
   - `spring.cloud.loadbalancer.cache.ttl` 保持 `5s`，避免网关早于下游启动时长时间缓存空实例列表返回 503。

---

## 四、网关测试规范

- 使用 `MockHttpServletRequest` / `MockHttpServletResponse`、`MockRestServiceServer`、`MockMvc` 等标准 Servlet 测试工具。
- 变更路由或过滤器后，必跑 `./gradlew :eagle-services:eagle-gateway-service:test`。
