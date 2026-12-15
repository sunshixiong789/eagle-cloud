# Eagle Cloud Kubernetes Helm 部署说明

独立 System 使用 `prod` 时，需通过 Consul KV 或 Secret 注入 `EAGLE_STORAGE_MINIO_ENDPOINT`、`EAGLE_STORAGE_MINIO_ACCESS_KEY`、`EAGLE_STORAGE_MINIO_SECRET_KEY` 和 `EAGLE_FILE_BUCKET`。存量文件先按[部署手册](../../eagle-services/docs/production-compose.md)迁移。

本目录提供面向所有 Eagle Cloud 微服务（包括基于 `scaffoldService` 生成的业务服务）的通用 Helm Chart [eagle-service](eagle-service/Chart.yaml)，内建以下生产基线约束：

- **业务端口与管理端口隔离**：`/actuator/health/{liveness,readiness}` 与 Prometheus 抓取只走独立 `management` 端口，公网 Ingress 仅转发 `http` 端口。
- **非 root 容器安全上下文**：`runAsNonRoot: true`、`allowPrivilegeEscalation: false`、`capabilities.drop: [ALL]`。
- **灰度发布友好**：通过 `--set grayTag=canary` 自动注入 `EAGLE_GRAY_TAG=canary`（Consul `metadata.gray`）与 Pod 标签。
- **OTLP 与采样率控制**：`tracing.samplingProbability`（默认 `0.1`）与 `tracing.otlpEndpoint`。

## 常用安装命令

```bash
# 安装 / 升级 Gateway
helm upgrade --install eagle-gateway ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-gateway.yaml \
  --set tracing.otlpEndpoint=http://tempo.observability:4318/v1/traces

# 安装 / 升级 Auth（需挂载 Secret jwt-keystore 与注入 CONSUL_TOKEN / 数据库凭据）
helm upgrade --install eagle-auth ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-auth.yaml \
  --set serviceMonitor.enabled=true

# 安装 / 升级 System
helm upgrade --install eagle-system ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-system.yaml

# 部署灰度泳道实例
helm upgrade --install eagle-system-canary ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-system.yaml \
  --set fullnameOverride=eagle-system-canary \
  --set grayTag=canary \
  --set autoscaling.enabled=false \
  --set replicaCount=1
```
