# Eagle Cloud 压测基线脚本（k6）

本目录提供针对 `eagle-gateway-service` 及核心下游链路的 **可重复压测与治理验证脚本**。

## 脚本清单

| 脚本 | 用途 | 关键验证点 |
|---|---|---|
| [gateway-baseline.js](gateway-baseline.js) | 网关稳态基线压测（爬坡至 30 VU） | `/actuator/health`、`/.well-known/openid-configuration`、`/internal/**` 外部 403 拦截、可选已鉴权 `/system/users` 分页查询；SLO：`p(95) < 200ms`、`p(99) < 500ms`、错误率 `< 1%` |
| [gray-routing-smoke.js](gray-routing-smoke.js) | 灰度染色流量分流压测对照 | 同时压测基线通道与携带 `X-Eagle-Gray` 通道，核验 `X-Request-Id`、`X-Trace-Id` 与双通道成功率 |
| [rate-limit-stress.js](rate-limit-stress.js) | 网关边缘 Redis 令牌桶限流冲击 | 以 40 RPS 冲击限流规则路径（默认 `/login`），验证触发 HTTP `429` 与标准 `ErrorResult` JSON |

## 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `BASE_URL` | `http://localhost:8080` | 网关入口基地址 |
| `GRAY_TAG` | 空（`gray-routing-smoke.js` 默认 `canary`） | `X-Eagle-Gray` 染色标签 |
| `BEARER_TOKEN` | 空 | 可选 JWT Access Token，提供后追加验证需要鉴权的业务路径 |
| `TARGET_PATH` | `/login` | 限流或灰度压测目标路径 |

## 执行方式

### 方式一：本机安装 k6

```bash
k6 run perf/k6/gateway-baseline.js

# 携带 JWT 验证鉴权业务接口
BEARER_TOKEN="<access-token>" k6 run perf/k6/gateway-baseline.js

# 验证灰度链路
GRAY_TAG="canary" k6 run perf/k6/gray-routing-smoke.js

# 验证限流阈值触发 429
TARGET_PATH="/login" k6 run perf/k6/rate-limit-stress.js
```

### 方式二：Docker 零依赖执行

```bash
docker run --rm -i --network host grafana/k6 run - < perf/k6/gateway-baseline.js

docker run --rm -i --network host -e BASE_URL=http://localhost:8080 -e GRAY_TAG=canary \
  grafana/k6 run - < <(cat perf/k6/gray-routing-smoke.js)
```

> 说明：由于 Docker `stdin`（`run -`）不会挂载本地目录，使用 `lib/config.js` 相对引用的脚本建议在本机 `k6` 执行，或将目录只读挂载后运行：
> ```bash
> docker run --rm --network host -v "$PWD/perf/k6:/scripts:ro" grafana/k6 run /scripts/gateway-baseline.js
> ```

## 观测联动

- 压测期间可在 Prometheus（`:9091`）查看 JVM、Tomcat、HikariCP、Resilience4j 与 HTTP `http_server_requests_seconds_*` P95/P99；
- 若开启 `EAGLE_TRACING_OTLP_ENDPOINT=http://tempo:4318/v1/traces`，可按响应头 `X-Trace-Id` 在 Grafana Tempo（`:3000`）检索全链路 Span。

## 安全提醒

- **严禁直接对生产环境执行 `rate-limit-stress.js` 或未协调的高并发脚本**。
- 测试固定在非生产或独立压测环境执行，并提前确认灰度实例与限流阈值符合预案。
