# eagle-tracing-starter — 分布式链路追踪（Brave / B3 / Zipkin）

## 何时使用

- 微服务跨服务调用追踪
- 日志关联（`traceId` / `spanId` 注入 MDC）
- 与 `eagle-restclient-starter` / `eagle-amqp-starter` 自动协作

## 何时不要使用

- 单体应用无跨服务调用
- 不接入 Zipkin / Tempo（采集了不消费）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-tracing-starter')
```

```yaml
eagle.tracing:
  sampling-probability: 0.1          # 0.0–1.0，生产建议 0.1
  zipkin:
    endpoint: ${ZIPKIN:http://zipkin:9411/api/v2/spans}
```

## 自动生效的能力

| 能力 | 说明 |
|---|---|
| `traceId` / `spanId` 自动生成 | 入口请求自动起 trace；下游延续 |
| MDC 注入 | 日志 pattern `%X{traceId}` 可输出 |
| RestClient 透传 | `eagle-restclient-starter` 复用 Micrometer Observation 自动传播 B3/W3C 头 |
| RabbitMQ 透传 | `eagle-amqp-starter` 默认开启 `spring.rabbitmq.template/listener.simple.observation-enabled=true` |
| HTTP Server 自动 instrument | WebMVC / WebFlux 自动起 Span |
| 自动配置 Bean | `TracingAutoConfiguration` 注册 `eagleTracingSamplerCustomizer`、兜底 `defaultTracingObservationHandler`；配置 `eagle.tracing.zipkin.endpoint` 时激活 `ZipkinConfiguration` 注册 `OkHttpSender` 与 `AsyncZipkinSpanHandler` |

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

| key                                  | 类型     | 默认    | 说明                  |
|--------------------------------------|--------|-------|---------------------|
| `eagle.tracing.sampling-probability` | float  | `1.0` | 采样率（生产建议 0.1）       |
| `eagle.tracing.zipkin.endpoint`      | String | —     | Zipkin 上报地址（不配则不上报） |

⚠️ **没有 `eagle.tracing.enabled` 字段**——引入即生效，不引入即停用。

## 常见错误

- ❌ 生产采样率 1.0 → ✅ 0.05–0.1
- ❌ 业务代码手动 `MDC.put("traceId", ...)` → ✅ starter 自动注入
- ❌ `@Async` 线程自动透传 Trace 上下文 → ✅ `TracingAutoConfiguration` 与 `AsyncConfig` 默认未给 `taskExecutor` 挂 `TaskDecorator`，异步需透传 Trace 请在自定义执行器配置 `ContextPropagatingTaskDecorator`（或使用 Reactor 自动传播）
- ❌ `eagle.tracing.zipkin.endpoint: ""` 配成空串 → ✅ `@ConditionalOnProperty` 只要属性存在就会激活 `ZipkinConfiguration` 并导致 `OkHttpSender` 初始化失败；不上报时应不配置该键
- ❌ 配置 `eagle.tracing.enabled` → ✅ 该字段不存在
- ❌ 默认采样率以为是 `0.1` → ✅ 实际默认 **`1.0`**（全采样），生产必须显式调低

## 关联规则

- `.agents/rules/05-security.md` — MDC + 日志格式
