# eagle-gateway-service 模块规则

本服务基于 **Spring Cloud Gateway Server WebMVC**（纯 Servlet + Java 25 虚拟线程），`spring.application.name` 为 `gateway-server`。改动前如需完整细节，请读取 `../../.agents/rules/09-gateway.md`。

## 隔离与架构红线

- **业务零侵入**：禁止 import 任何业务服务包（`com.eagle.auth.*`、`com.eagle.system.*`），禁止直接连接业务数据库或实现业务领域判断。
- **禁止回流 WebFlux / Reactor**：严禁引入 `org.springframework.web.reactive.*`、`org.springframework.web.server.*`、`reactor.core.publisher.*`、`GlobalFilter`（由 `ArchitectureBoundaryTest` 静态拦截）。
- **Filter / 异常处理顺序**：`Ordered.HIGHEST_PRECEDENCE` 为 `Integer.MIN_VALUE`，**严禁对其做减法**（会整数溢出为正数），所有 Filter 顺序必须从 `HIGHEST_PRECEDENCE` 向正方向递增；新增或调整 Filter / `@RestControllerAdvice` 前先核对 `09-gateway.md` 中的顺序表。

## 配置与测试要点

- 路由配置前缀为 `spring.cloud.gateway.server.webmvc.*`（非 `webflux`），下游超时走 `spring.http.clients.connect-timeout` / `read-timeout`（不存在 `webmvc.httpclient.*`）。
- 无 WebFlux 式 `discovery.locator` 自动路由，新增下游服务须在 `routes` 中显式声明 `lb://<serviceId>`；WebSocket 路由不挂熔断与重试。
- 单元测试使用 `MockHttpServletRequest` / `MockHttpServletResponse`、`MockRestServiceServer`、`MockMvc`。

## 常用验证命令

```bash
./gradlew :eagle-services:eagle-gateway-service:test :eagle-services:eagle-gateway-service:checkstyleMain
```
