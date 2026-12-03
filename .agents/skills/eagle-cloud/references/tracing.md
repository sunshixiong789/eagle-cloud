---
name: eagle-tracing
description: Use when configuring distributed tracing in eagle-cloud projects — OpenTelemetry/W3C TraceContext/OTLP integration, Tempo/Prometheus observability, traceId/spanId MDC injection for log correlation, sampling probability
---

# eagle-tracing-starter — 分布式链路追踪（OpenTelemetry / W3C / OTLP）

## 何时使用

- 微服务跨服务调用追踪
- 日志关联（`traceId` / `spanId` 注入 MDC）
- 与项目 `RestClient` / `RabbitMQ` 自动协作

## 何时不要使用

- 单体应用无跨服务调用
- 不接入 OTLP Collector / Grafana Tempo / Jaeger（采集了不消费）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-tracing-starter')
```

```yaml
eagle.tracing:
  sampling-probability: 0.1          # 0.0–1.0，生产建议 0.1
  otlp:
    endpoint: ${EAGLE_TRACING_OTLP_ENDPOINT:http://tempo:4318/v1/traces}
```

## 自动生效的能力

| 能力 | 说明 |
|---|---|
| `traceId` / `spanId` 自动生成 | 入口请求自动起 trace；下游延续（W3C TraceContext `traceparent`） |
| Prometheus 指标导出 | 传递引入 `micrometer-registry-prometheus`，服务在 `prod` 隔离管理端口暴露 `/actuator/prometheus` |
| MDC 注入 | 日志 pattern `%X{traceId}` 可输出；`prod` 启用 `logging.structured.format.console: ecs` |
| HTTP 透传 | 通过 Micrometer Observation 自动传播 W3C TraceContext 头 |
| HTTP Server 自动 instrument | WebMVC 自动起 Span |

## Logback 日志格式（推荐）

```xml

<pattern>
    %d{yyyy-MM-dd HH:mm:ss.SSS} [%thread] %-5level
    [traceId=%X{traceId},spanId=%X{spanId}]
    %logger{36} - %msg%n
</pattern>
```

## 自定义 Span（特殊场景）

```java

@RequiredArgsConstructor
public class ComplexService {
    private final Tracer tracer;     // Micrometer Tracing API

    public void doWork(Long userId) {
        Span span = tracer.nextSpan().name("complex-work").start();
        try (Tracer.SpanInScope ws = tracer.withSpanInScope(span)) {
            span.tag("biz.userId", userId.toString());
            // 业务...
        } finally {
            span.end();
        }
    }
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.tracing.sampling-probability` | float | `1.0` | 采样率（生产建议 0.1） |
| `eagle.tracing.otlp.endpoint` | String | — | OTLP HTTP 上报端点（为空/空白时不启用） |
| `eagle.tracing.otlp.timeout` | Duration | `10s` | OTLP 上报超时时间 |
| `eagle.tracing.otlp.compression` | String | `gzip` | 压缩算法（`gzip` / `none`） |
| `eagle.tracing.otlp.headers` | `Map<String, String>` | `{}` | 附加请求头 |

⚠️ **没有 `eagle.tracing.enabled` 字段**——引入即生效，不引入即停用。

## 常见错误

- ❌ 生产采样率 1.0 → ✅ 0.05–0.1
- ❌ 业务代码手动 `MDC.put("traceId", ...)` → ✅ starter 自动注入
- ❌ `@Async` 线程断链丢失 Trace 与灰度标记 → ✅ `AsyncConfig` 已默认挂载 `EagleContextPropagatingTaskDecorator`，自动透传 MDC、`PressureTestContext` 与 Micrometer/OpenTelemetry 上下文
- ❌ 配置 `eagle.tracing.enabled` → ✅ 该字段不存在
- ❌ 默认采样率以为是 `0.1` → ✅ 实际默认 **`1.0`**（全采样），生产必须显式调低

## 关联规则

- `.agents/rules/05-security.md` — MDC + 日志格式
