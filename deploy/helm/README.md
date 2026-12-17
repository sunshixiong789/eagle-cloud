# Eagle Cloud Kubernetes Helm 部署说明

独立 System 使用 `prod` 时，需通过 Consul KV 或 Secret 注入 `EAGLE_STORAGE_MINIO_ENDPOINT`、`EAGLE_STORAGE_MINIO_ACCESS_KEY`、`EAGLE_STORAGE_MINIO_SECRET_KEY` 和 `EAGLE_FILE_BUCKET`。存量文件先按[部署手册](../../eagle-services/docs/production-compose.md)迁移。

本目录提供面向所有 Eagle Cloud 微服务（包括基于 `scaffoldService` 生成的业务服务）的通用 Helm Chart [eagle-service](eagle-service/Chart.yaml)，内建以下生产基线约束：

- **业务端口与管理端口隔离**：`/actuator/health/{liveness,readiness}` 与 Prometheus 抓取只走独立 `management` 端口，公网 Ingress 仅转发 `http` 端口。
- **非 root 容器安全上下文**：`runAsNonRoot: true`、`allowPrivilegeEscalation: false`、`capabilities.drop: [ALL]`。
- **灰度发布友好**：通过 `--set grayTag=canary` 自动注入 `EAGLE_GRAY_TAG=canary`（Consul `metadata.gray`）与 Pod 标签。
- **OTLP 与采样率控制**：`tracing.samplingProbability`（默认 `0.1`）与 `tracing.otlpEndpoint`。

## 使用已签收候选

在候选版本仓库根目录执行，先按[生产准入](../release/README.md)准备受保护的签收包。Chart 禁止仅传标签、空摘要或其他服务的镜像。由发布环境提供 `EAGLE_APPROVAL_SHA256`，不允许根据工作区临时生成。每个服务的最后一份 values 由同一份批准清单生成。

```bash
set -eu
approval=/etc/eagle/approval.json
values=$(mktemp -d)
for service in system auth gateway; do
  python3 -B deploy/release/admission.py "$approval" services helm-values --service "$service" > "$values/$service.json"
  helm upgrade --install "eagle-$service" deploy/helm/eagle-service \
    --namespace eagle --wait -f "deploy/helm/values-$service.yaml" -f "$values/$service.json"
done
python3 -B deploy/release/admission.py "$approval" services kubernetes --namespace eagle
```

按现场配置补充 Secret、监控和资源参数。灰度实例也使用对应服务的批准 values。运行核对读取指定命名空间内各标准 Deployment 的期望副本和实际 Pod，检查所有副本就绪、声明的引用和运行时 imageID。自定义工作负载名称或额外灰度实例需单独核对。失败时停止切流，按上一份已批准的完整清单恢复。
