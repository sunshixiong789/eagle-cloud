# 网关边界与 Gateway WebMVC

本文件约束 `eagle-gateway-service`（基于 **Spring Cloud Gateway Server WebMVC** + Servlet + Java 25 虚拟线程），防止引入业务耦合或 WebFlux / Reactor 写法。

---

## 一、网关职责与隔离红线

网关只负责路由转发、CORS、链路追踪、请求增强、统一异常包装与 OpenAPI 文档聚合，**业务零侵入**。

- **禁止**在 `eagle-gateway-service` 中 import 任何业务服务包（`com.eagle.auth.*`、`com.eagle.system.*`）—— 由 `ArchitectureBoundaryTest` 在测试期静态拦截。
- **禁止**在网关实现业务领域判断或直接连业务数据库；网关与下游服务的唯一交互通道是路由配置、HTTP 请求/响应及透传的 JWT / Trace 上下文。
- **禁止**引入 WebFlux / Reactor 依赖（`org.springframework.web.reactive.*`、`org.springframework.web.server.*`、`reactor.core.publisher.*`、`GlobalFilter`）—— 由 `ArchitectureBoundaryTest` 扫描拦截。

---

## 二、Filter 与异常处理顺序约定

Servlet `Ordered.HIGHEST_PRECEDENCE` 为 `Integer.MIN_VALUE`，**严禁**对它做减法（会整数溢出变成正数），顺序必须从 `HIGHEST_PRECEDENCE` 向正方向递增：

| 组件 | 顺序（`Ordered`） | 职责 |
|---|---|---|
| `RequestIdMdcFilter`（common-starter） | `Ordered.HIGHEST_PRECEDENCE` | 解析或生成 `X-Request-Id` 写入 MDC 与响应头 |
| `CorsFilter`（`GatewayCorsConfig`） | `Ordered.HIGHEST_PRECEDENCE + 1` | 单点处理全路径 CORS；`prod`/`staging` 禁止 `*`/全网通配 + `allowCredentials=true` |
| `RequestEnrichmentFilter` | `Ordered.HIGHEST_PRECEDENCE + 5` | 基于 `trusted-proxies` 解析真实客户端 IP，注入 `X-Request-Id` / `X-Real-IP` 及默认安全响应头 |
| `GatewayTenantHeaderFilter` | `Ordered.HIGHEST_PRECEDENCE + 7` | 继承 `TenantHeaderValidationFilter`：校验外部请求头 `X-Tenant-Id` 格式并配合下游防护租户头伪造 |
| `GatewayIpBlacklistFilter` | `Ordered.HIGHEST_PRECEDENCE + 8` | 静态配置 + Redis Set 动态黑名单 IP 拦截（Caffeine 短 TTL 缓存，返回 403） |
| `InternalPathBlockingFilter` | `Ordered.HIGHEST_PRECEDENCE + 10` | 拦截含 `/internal/`（含多级编码/矩阵参数）及下游 `/actuator/` 的外部访问返回 403；放行请求剥离 `X-Internal-Token` |
| `GatewayRateLimitFilter` | `Ordered.HIGHEST_PRECEDENCE + 15` | Redis 原子令牌桶边缘限流（支持 `IP` / `USER` / `API_KEY` / `GLOBAL` 维度与 Redis Hash 动态阈值覆盖；多租户开启时按 JWT `tenant_id` 分桶隔离） |
| `PressureTestFilter`（common-starter） | `Ordered.HIGHEST_PRECEDENCE + 20` | 透传全链路压测标记 |
| `RequestLoggingFilter` | `Ordered.HIGHEST_PRECEDENCE + 30` | 回写 `X-Trace-Id` 响应头并记录请求耗时与状态码（探活路径降为 DEBUG） |
| `GatewayExceptionHandler` | `@Order(Ordered.HIGHEST_PRECEDENCE)` | 排在 `GlobalExceptionHandler` 之前，将无实例/熔断/超时/断连映射为 504 / 503 / 502 |
| `GatewayFallbackController` | `/fallback/{service}` | 承载 `CircuitBreaker` 转发的降级请求，输出与 `ErrorResult` 一致的 504 / 503 / 502 JSON |

> 修改或新增 `Filter` / `@RestControllerAdvice` 时，必须核对 `@Order` 优先级，防止响应头重复或异常被通用处理器吞成 500。

---

## 三、Gateway WebMVC 配置约定

1. **属性前缀**：使用 `spring.cloud.gateway.server.webmvc.*`（不是 `webflux`）。
   - `trusted-proxies`：匹配可信代理的 Java 正则，未配置时 `XForwardedHeadersFilter` 不会向下游注入 `X-Forwarded-*` 头，`RequestEnrichmentFilter` 亦据此决定是否采纳 `X-Forwarded-For` / `X-Real-IP`。
   - `x-forwarded-request-headers-filter.*`：显式保持 `enabled: true` 及各 `*-append: true`。
   - `websocket.allowed-origin-patterns`：显式配置（基线 `*`、`prod` 绑定 `CORS_ALLOWED_ORIGINS`），否则 `OriginHandshakeInterceptor` 默认拒绝所有跨源 WebSocket 握手。
   - `routes`：Gateway WebMVC **不提供**自动服务发现路由，新增业务服务须在 `routes` 中显式声明（`lb://<serviceId>`），更具体的路径写在兜底前缀路由之前；HTTP 路由可按需挂载 `CircuitBreaker`（`fallbackPath: /fallback/{svc}`）与仅限 `GET` 的 `Retry`，WebSocket 长连接路由不挂熔断与重试。
2. **下游代理超时**：使用 Spring Boot 标准 HTTP 客户端配置 `spring.http.clients.connect-timeout` / `read-timeout`（作用于 WebMVC Gateway 使用的 `RestClient`），不存在 `webmvc.httpclient.*` 键；Resilience4j `disable-time-limiter: true` 避免默认 1s TimeLimiter 误杀长请求。
3. **WebSocket 代理**：类路径保留 `spring-boot-starter-websocket` 后，`lb://system` 路由会自动识别 `Upgrade: websocket` 请求并透明代理升级，无需写 `lb:ws://`。
4. **Tomcat 连接上限**：`server.tomcat.max-connections` 保持 `20000`（不低于下游 `system`），避免高并发长连接先撞 Tomcat 默认 8192 上限。
5. **Consul KV 与 LoadBalancer TTL**：
   - 网关 `spring.application.name` 是 **`gateway-server`**（不是容器名 `gateway`），KV 路径为 `config/gateway-server,<profile>/data`。
   - `spring.cloud.loadbalancer.cache.ttl` 保持 `5s`，避免网关早于下游启动时长时间缓存空实例列表返回 503。

---

## 四、网关测试规范

- 使用 `MockHttpServletRequest` / `MockHttpServletResponse`、`MockRestServiceServer`、`MockMvc` 等标准 Servlet 测试工具。
- 变更路由或过滤器后，必跑 `./gradlew :eagle-services:eagle-gateway-service:test`。
