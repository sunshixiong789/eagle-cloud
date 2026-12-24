# eagle-gateway-service

Eagle 平台 **API 网关**，基于 **Spring Cloud Gateway Server WebMVC**（Servlet + 虚拟线程），承担流量入口、路由、CORS、链路追踪、请求增强、OpenAPI 文档聚合。

默认监听 `:8080`，Consul 注册名是 **`gateway-server`**（不是 compose 服务名 `gateway`）。

## 定位

- **统一入口**：浏览器 / 移动端 / 第三方调用的唯一入口
- **纯路由 + Header 透传**：网关 **不做** JWT 验签 / 用户身份提取（已下沉到下游 `eagle-resource-server-starter`）
- **显式路由 + 服务发现**：Consul 解析 `lb://auth` / `lb://system`，支持 `spring-boot-starter-websocket` 透明代理 `/system/ws-stomp`
- **CORS 与 WebSocket 跨域**：由 `GatewayCorsConfig` 注册唯一 Servlet `CorsFilter` 处理 HTTP CORS；`spring.cloud.gateway.server.webmvc.websocket.allowed-origin-patterns` 同步控制 WebSocket 握手跨域
- **请求增强与可信 IP**：基于 `trusted-proxies` 解析真实客户端 IP，注入 `X-Request-Id` / `X-Real-IP` 及默认安全响应头
- **内部路径与下游探针拦截**：外部访问任何含 `/internal/`（含编码/矩阵参数绕过）或下游 `/actuator/**` 一律返回标准 `ErrorResult` 403，放行请求剥离 `X-Internal-Token`
- **边缘限流、租户头校验、IP 黑名单与动态治理**：`GatewayTenantHeaderFilter`（`HIGHEST_PRECEDENCE + 7`）校验外部 `X-Tenant-Id` 请求头格式并配合下游防租户头伪造；`GatewayIpBlacklistFilter` 支持静态 + Redis Set 热更新黑名单（Caffeine 短 TTL 缓存）；`GatewayRateLimitFilter` 基于 Redis 原子令牌桶支持 `IP` / `USER` / `API_KEY` / `GLOBAL` 多维度限流（多租户开启时按 JWT `tenant_id` 分桶隔离），并支持通过 Redis Hash 热覆盖阈值与维度；HTTP 路由按需接入 Resilience4j `CircuitBreaker` 与 `GET` 请求重试
- **链路追踪**：`eagle-tracing-starter`（OpenTelemetry / W3C TraceContext / OTLP + Prometheus）
- **OpenAPI 聚合**：按 Consul 实例 metadata `spring-doc` 动态发现下游 `/v3/api-docs` 并改写 `servers`
- **统一错误响应**：路由代理超时 / 下游不可达返回与业务一致的 JSON（504 / 503 / 502）

## 为什么网关不做 JWT 鉴权

历史上曾经在网关层做 JWT 验签，导致：

1. 概念错位：网关并非 OAuth2 Resource Server，自己没有受保护的领域资源
2. 双重鉴权：Spring Security 默认 filter chain 覆盖自定义白名单，`/actuator/health` 也被 401

现状：**网关纯路由**。OAuth2 规范路径（`/oauth2/**`、`/.well-known/**`、` /userinfo`、`/login`）按原路径透传到 **auth-service**。

## 依赖

```
eagle-common-starter
eagle-tracing-starter

spring-cloud-starter-gateway-server-webmvc
spring-boot-starter-websocket
spring-cloud-starter-loadbalancer
springdoc-openapi-starter-webmvc-ui

spring-cloud-starter-consul-discovery
spring-cloud-starter-consul-config
```

## 主要组件

| 组件 | 作用 |
|---|---|
| `RequestEnrichmentFilter` | 基于可信代理提取客户端 IP，注入 `X-Request-Id` + `X-Real-IP` + 安全响应头，并保持 `X-Request-Id` 单值覆盖 |
| `GatewayTenantHeaderFilter` | 继承 `TenantHeaderValidationFilter`（`HIGHEST_PRECEDENCE + 7`），校验外部 `X-Tenant-Id` 格式并配合下游防租户头伪造 |
| `GatewayIpBlacklistFilter` + `GatewayDynamicGovernanceService` | 静态 + Redis Set 黑名单拦截（`HIGHEST_PRECEDENCE + 8`）及 Redis Hash 动态限流覆盖 |
| `InternalPathBlockingFilter` | 拦截含 `/internal/` 与下游 `/actuator/` 的外部请求返回 403；放行请求剥离 `X-Internal-Token` |
| `GatewayRateLimitFilter` | Redis 原子令牌桶边缘限流（`HIGHEST_PRECEDENCE + 15`，支持 `IP`/`USER`/`API_KEY`/`GLOBAL`、多租户 JWT `tenant_id` 分桶隔离与动态覆盖） |
| `RequestLoggingFilter` | 回写 `X-Trace-Id` 响应头，记录耗时、状态码与 `traceId`（探活路径 DEBUG 降噪） |
| `GatewayExceptionHandler` + `GatewayFallbackController` | 将无实例、熔断、超时与断连统一映射为 504 / 503 / 502 JSON |
| `GatewayOpenApiConfig` + `OpenApiProxyController` | 按 Consul metadata `spring-doc`（或本地 `static-targets`）聚合文档并重写 `servers` |
| `GatewayCorsConfig` + `GatewayResilienceConfig` | 唯一 Servlet `CorsFilter` + `prod`/`staging` fail-fast 校验 + Resilience4j 默认熔断参数 |

## 启动

```bash
export CONSUL_TOKEN=<service-token>   # local / 连远程 Consul 时必填
./gradlew :eagle-services:eagle-gateway-service:bootRun
```

| 端点 | 默认地址 | 说明 |
|---|---|---|
| Swagger UI（聚合） | http://localhost:8080/swagger-ui.html | 各服务接口聚合 |
| OpenAPI JSON | http://localhost:8080/v3/api-docs | 文档入口 |
| Auth 规范路径 | `/oauth2/**` `/.well-known/**` `/userinfo` `/login` `/logout` `/connect/**` | → `lb://auth` |
| Auth 业务 | `/accounts/**` `/sms/**` `/auth/**` | → `lb://auth` |
| System 业务 | `/system/**` | → `lb://system` |
| WebSocket / STOMP | `ws://localhost:8080/system/ws-stomp` | → `lb://system`（StripPrefix=1，自动升级代理） |
| Actuator | http://localhost:8080/actuator/{health,info,gateway} | 健康检查 / 路由列表 |

## 关键配置

### 显式路由（`spring.cloud.gateway.server.webmvc.routes`）

OAuth2 / OIDC 客户端必须按 discovery 里的字面 URL 发请求，这些路径不能加服务名前缀，也不能 rewrite：

```yaml
routes:
  - id: auth-oauth2
    uri: lb://auth
    predicates: [Path=/oauth2/**,/.well-known/**,/userinfo,/logout,/connect/**]

  - id: auth-userinfo-alias
    uri: lb://auth
    predicates: [Path=/auth/userinfo]
    filters: [StripPrefix=1]

  - id: auth-login
    uri: lb://auth
    predicates: [Path=/login,/login/**]

  - id: auth-account
    uri: lb://auth
    predicates: [Path=/accounts/**,/sms/**]

  - id: system-server-ws
    uri: lb://system
    predicates: [Path=/system/ws-stomp,/system/ws-stomp/**]
    filters: [StripPrefix=1]

  - id: auth-service
    uri: lb://auth
    predicates: [Path=/auth/**]
    filters: [StripPrefix=1]

  - id: system-service
    uri: lb://system
    predicates: [Path=/system/**]
    filters: [StripPrefix=1]
```

### 下游超时

使用 Spring Boot 标准 HTTP 客户端配置：`spring.http.clients.connect-timeout` / `read-timeout`（作用于 WebMVC Gateway 使用的 `RestClient`）。

### Consul

通过 `CONSUL_HOST` / `CONSUL_PORT` / `CONSUL_TOKEN` / `CONSUL_INSTANCE_IP` 配置。KV 路径是 `config/gateway-server,<profile>/data`，**不是** `config/gateway,...`。

配置中心热更新关闭，改完 KV 需重启。详见 [`../docs/consul-config.md`](../docs/consul-config.md)。

## 请求流转

```
Client ──→ Gateway (Servlet + Virtual Threads)
            ├─ 1. RequestIdMdcFilter（HIGHEST_PRECEDENCE，写 MDC）
            ├─ 2. CorsFilter（HIGHEST_PRECEDENCE + 1）
            ├─ 3. RequestEnrichmentFilter（HIGHEST_PRECEDENCE + 5，可信 IP / X-Request-Id / 安全头）
            ├─ 4. GatewayTenantHeaderFilter（HIGHEST_PRECEDENCE + 7，校验 X-Tenant-Id 格式防伪造）
            ├─ 5. GatewayIpBlacklistFilter（HIGHEST_PRECEDENCE + 8，静态 + Redis 黑名单 IP 拦截）
            ├─ 6. InternalPathBlockingFilter（HIGHEST_PRECEDENCE + 10，拦截 /internal/** 与下游 /actuator/**）
            ├─ 7. GatewayRateLimitFilter（HIGHEST_PRECEDENCE + 15，多维度 Redis 令牌桶限流 + 多租户分桶 + 动态覆盖）
            ├─ 8. PressureTestFilter（HIGHEST_PRECEDENCE + 20，压测/灰度染色标记）
            ├─ 9. RequestLoggingFilter（HIGHEST_PRECEDENCE + 30，X-Trace-Id 与耗时日志）
            └─→ Gateway WebMVC RouterFunction（lb://auth / lb://system + CircuitBreaker + GET Retry）
                    ├─ RequestIdMdcFilter 读 X-Request-Id → MDC
                    └─ eagle-resource-server-starter 校验 JWT
```

异常响应：

```json
{
  "timestamp": "2026-05-11T02:00:00Z",
  "status": 503,
  "error": "Service Unavailable",
  "message": "服务暂时不可用，请稍后重试",
  "path": "/system/users",
  "errorCode": null,
  "requestId": "4f9e8a12-3456-..."
}
```

## 新增下游服务

1. 下游注册到同一 Consul，并设置实例 metadata：`spring-doc=<alias>`、`spring-doc-name=<显示名>`
2. metadata 必须写 Consul 原生 Meta；写成 tags 时网关 `getMetadata()` 取不到，聚合恒为空
3. 在 `spring.cloud.gateway.server.webmvc.routes[]` 中追加显式路由；更具体的路由放在兜底之前
4. 内部 API 一律挂在 `/internal/**`，由网关统一拦截

## 容器化

```bash
./gradlew :eagle-services:eagle-gateway-service:stageBootJar
docker build -f eagle-services/Dockerfile \
  --build-arg JAR_FILE=eagle-gateway-service/build/docker/application.jar \
  --build-arg SERVER_PORT=8080 \
  -t eagle/gateway-service:2.0.0 eagle-services
```

compose 注入的引导变量：`SPRING_PROFILES_ACTIVE` / `CONSUL_*` / `JAVA_OPTS`。其余配置进 Consul KV。

## 注意事项

- 全仓已统一为 Servlet / WebMVC + 虚拟线程，禁止在网关引入 WebFlux / Reactor 依赖
- 生产 `allowedOriginPatterns` 必须枚举具体域名，禁止 `*` + `allowCredentials: true`
- 生产关闭 `springdoc.api-docs.enabled` / `springdoc.swagger-ui.enabled`
- 网关不做鉴权：新增需登录的端点，确保下游未把它放进 `eagle.resource-server.permit-paths`
