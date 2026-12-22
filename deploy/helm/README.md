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
for service in auth system gateway; do
  python3 -B deploy/release/admission.py "$approval" services helm-values --service "$service" > "$values/$service.json"
  helm upgrade --install "eagle-$service" deploy/helm/eagle-service \
    --namespace eagle --wait -f "deploy/helm/values-$service.yaml" -f "$values/$service.json"
done
python3 -B deploy/release/admission.py "$approval" services kubernetes --namespace eagle
```

按现场配置补充 Secret、监控和资源参数。灰度实例也使用对应服务的批准 values。自定义工作负载名称或额外灰度实例需单独核对。默认使用当前 kubectl 上下文。管理多个集群时，Helm 使用 `--kube-context`，准入脚本使用 `--context`，两处指定同一上下文。

生产部署时，按[签收下限](../release/README.md#kubernetes-签收下限)填写受保护的服务拓扑。最后一份 values 同时绑定镜像、`topology.minReplicas` 和 `topology.minNodes`。固定副本数或 HPA 下限低于签收值时渲染失败。多节点部署依赖集群支持 `topologySpreadConstraints.minDomains`，按 `kubernetes.io/hostname` 分散调度。可用主机不足时应补齐资源，保持不满足分布约束的副本待调度。

切流前的检查账号需要在目标命名空间内读取 Deployment，列出 ReplicaSet、Pod 和 HorizontalPodAutoscaler。多节点部署还需有权读取实际运行副本的 Node 对象。Auth 和 System 需受限的 pods/proxy GET 权限读取各管理端口的 /actuator/prometheus。脚本只执行读取，不调整副本或切换流量。

1. 判断每个标准 Deployment 的模板镜像是否与签收摘要一致，控制器是否已处理当前代次，滚动更新、就绪与可用副本数是否均等于期望数。暂停、删除中及残留旧副本均须等待处理。
2. 根据控制器 UID 和修订号定位当前 ReplicaSet，校验模板镜像及每个 Pod 的归属、Running 状态和整体 Ready 条件，同时核对应用容器的声明镜像、就绪标记和实际 imageID。
3. 逐服务检查实际副本、调度节点和不同主机标签的数量。多节点部署的 Node 须处于 Ready 且未在删除，缺少主机标签时阻断切流。检查所有以该 Deployment 为目标的 HPA 缩容下限。Auth、System 还须按[数据库预算](../release/README.md#kubernetes-签收下限)验证扩容上限、滚动增量、模板和 Pod 的数据库归属及每池上限。各实例恰有一个 Hikari 池且实测上限一致。
4. 全部服务检查完毕后复读 Pod 和 Deployment。Pod 换代、对象资源版本变化时本次结果作废，待稳定后重新执行整批检查。验收与切流之间如有新的变更也需重新执行。滚动升级、扩缩容和重新调度后均应复查。任何失败均停止切流，回退时使用上一份已批准的完整清单并重新核验。

不同 Node 和主机标签无法证明虚拟机拥有独立物理宿主。仍须单列验证物理主机退出、剩余容量和核心写入对账。

## 单体部署

按[单体签收](../release/README.md#单体签收)在安装时选定 `lite` 或 `ha`。站点 values 提供数据库、Redis、签名材料、资源和健康检查等配置，保留签收值的最终优先级。不要重复注入规格、池上限或存储变量。

```bash
set -eu
approval=/etc/eagle/approval.json
mode=ha
values=$(mktemp)
python3 -B deploy/release/admission.py "$approval" "$mode" helm-values --service monolith > "$values"
helm upgrade --install eagle-monolith deploy/helm/eagle-service --namespace eagle --wait \
  -f /etc/eagle/monolith-site.yaml -f "$values"
python3 -B deploy/release/admission.py "$approval" "$mode" kubernetes --namespace eagle
```

- Lite 预建同命名空间的 PVC，核验账号须能读该 PVC。迁移旧目录前先备份并暂停写入，复制存量文件到新卷，核对清单和内容后挂到 `/data/eagle/storage`。准入检查可写挂载、PVC 名称、Bound 状态和实际卷名。升级期间预计有单实例重建窗口。禁止额外挂 HPA。
- HA 的所有副本使用同一 Secret，四个必填键为 `EAGLE_STORAGE_MINIO_ENDPOINT`、`EAGLE_STORAGE_MINIO_ACCESS_KEY`、`EAGLE_STORAGE_MINIO_SECRET_KEY` 和 `EAGLE_FILE_BUCKET`。先准备共享桶和存量数据。变更 Secret 时换名、重新签收并替换所有 Pod，核验双向上传、交叉下载和重建后原文一致。
- 核对 Deployment、当前 ReplicaSet 和运行 Pod 的声明。固定副本禁止附加 HPA，弹性部署只允许一个上下限均匹配的 HPA。提高上限或滚动增量前重新计算预算、签收并更新声明。

## 数据库副本预算

Auth 和 System 的部署值各分配 40 个连接，默认每副本 20 个，最多两个副本。默认 `rollingExtra=0`，滚动更新允许一次有一个不可用副本。调整 HPA 或固定副本前先按[主机演练手册](../verification/host-drill.md)逐个数据库核算，再修改 `database.allocated`、`database.pool` 和 `rollingExtra`。模板对单服务乘积做上限检查，部署时还需核对实际 Hikari 连接上限以及处于终止宽限期的 Pod。不要通过额外环境变量或 Consul 覆盖已核算的池。
