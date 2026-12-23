# Eagle Cloud 候选构建与验收

在仓库根目录使用 JDK 25、Python 3、Docker 和干净的 Git 工作区。按客户规模在安装时选定一种部署模式。发布流水线对精简单体、高可用单体和三服务分别运行生产配置，三组环境互相独立。

## 依赖耗时复核

无论是否带上版，`failureSmokeTest` 的原始和脱敏 JUnit 均须保留 GET 和 POST 各一条 REST 样本及嵌套事务指标。GET 调用 3 次，耗时 3,500–5,500 毫秒（含两端）。POST 调用 1 次，耗时 0–2,999 毫秒。两者恢复均为 204。调用次数、耗时与状态必须为整数，缺项、重复、越界和摘要不一致均拒收。旧版无回退目标的脱敏包可能未保存这些样本，按原版本保留历史结论，后续签收须重跑，禁止补填数据。

## 本机演练

下例在 Docker 引擎所在主机的回环地址启动临时仓库。确认端口空闲，且本机已有所需镜像或能访问镜像源。执行前在独立终端中确认没有其他任务正在写本仓库的 Gradle 报告。

```bash
python3 -B -m unittest discover -s deploy/release
registry=$(docker run --rm -d --network host -e REGISTRY_HTTP_ADDR=127.0.0.1:55167 registry:2)
trap 'docker stop "$registry"' EXIT
python3 -B deploy/release/candidate.py 2.0.0-RC1 127.0.0.1:55167
```

仓库关闭后本地临时地址失效。示例只向回环仓库推送带随机标识的候选镜像。`--offline` 只作用于 Gradle。可以用 `EAGLE_SMOKE_MINIO_IMAGE` 指定已有的兼容测试镜像，在验收记录中保留具体版本。

### 同一候选连续复验

在仅供本次复验的本机 Docker 执行器上确认无其他运行容器、无并发构建和压测。固定宿主机与 Docker CPU、内存和磁盘容量。使用上述环境执行 `python3 -B deploy/release/stability.py 2.0.0-V.1`，可用 `--port` 更换回环仓库端口。每次调用只构建一次四个服务镜像，不推广。冷启动要求执行器无活动容器，已由操作者暂停的容器不得参与演练。复验脚本不更改其他容器状态，保留离线依赖和已有基础镜像。预热两批沿用相同制品和执行器缓存，每一批均新建隔离服务和数据库。

依次执行故障、Lite、HA、三服务。每批独立检查提交、镜像摘要、运行标识、原始 JUnit、业务门槛及脱敏签收。遇到失败立即停止整轮，修复后从冷启动重新执行。保留单请求 10 秒、三服务整组 20 分钟和原性能门槛，不自动重试。

`build/stability/<批次>/execution.jsonl` 记录资源规格和三次验收结论。各子目录的 `timeline.jsonl` 按阶段保存就绪、注册、请求分类与耗时、连接等待、GC、用例起止和任务结果，`resources.jsonl` 记录磁盘剩余、系统负载和换页累计数。中断时先对照最后一条 end、当前 begin 和邻近采样。完整运行的结论见每批 `verified.json`。原始日志仅限受控本机保存，归档使用脱敏报告。宿主机后台负载变化仍需人工复核。

### 缓存签收

每个部署规格的多租户冒烟均采集五条 `P1_EVIDENCE cache`。探针只在一次性容器中清理对应样本，然后用真实 API 预热。从预热起点到各次 TTL 读取完成，用单调时钟记录累计毫秒数。按下表顺序采样，来源编号由命中键的类型识别，报告不包含 Redis 原键、用户或租户标识。

| 来源 | 区域 | 目标秒数 |
|---|---|---:|
| 1 | DICT_TYPE | 1800 |
| 2 | DICT_TYPES | 1800 |
| 3 | DASHBOARD_STATS | 300 |
| 4 | ANNOUNCEMENT_ACTIVE | 60 |
| 5 | ANNOUNCEMENT_CURSOR | 10 |

复核时逐行比对 `region`、`source`、`ttlSeconds`，只接受固定 `toleranceSeconds=2`。要求 `warmupMs` 非负、非递减且小于 8000，确保最短的 10 秒样本扣除计时及取整误差后仍有正余量。按 `ttlSeconds - floor(warmupMs / 1000) - 2 ≤ remainingSeconds ≤ ttlSeconds` 复算。缺字段、重复、错位和超界均拒绝。暂存候选也要求真实缓存样本。旧版缺字段的报告无法证明该项，须重新运行并下载同批制品，禁止手工补值。

## 发布检查

1. [Release 工作流](../../.github/workflows/release.yml) 先检查构建逻辑、模板及覆盖率。手动触发时指定版本，例如 `2.0.0-RC1`，使用隔离仓库。推送版本标签时才向 GHCR 推广并按开关发布 Maven 产物。
2. [候选脚本](candidate.py) 核对四个 JAR 的服务名和版本，将版本和提交写入镜像，保存 JAR 哈希，按推送所得摘要重新拉取并检查标签。部署时从清单选择 `monolith`，或同时选择 `gateway`、`auth`、`system`。
3. Redis 故障组使用本次提交的组件。另三组按摘要启动容器，核对运行 ID，精简单体销毁重建，高可用单体和三服务各启动第二组副本。检查各组 JUnit 用例、运行标识和 XML 摘要。失败、跳过、缺失、工作区变化或镜像不匹配均中止。
4. 在 `build/candidate/<运行标识>/` 保存 `manifest.json` 和各组 JSON。只有全部通过才允许按原摘要打版本标签，逐一核对推送结果，最后写入 `verified.json`。只有此文件的 `promoted` 为真且目标仓库中四个摘要匹配时才可按该清单部署。多镜像标签更新没有跨仓库原子性。中途失败时保留旧清单，禁止根据部分更新的标签部署。
5. 仅归档脱敏报告。保留旧镜像清单和数据库恢复点，回退时先核对迁移兼容性并停用重放操作。生产签收仍需完成[全部适用场景](../../docs/architecture/Eagle-Cloud-生产验收标准.md)。

## 版本推广与生产准入

1. 暂存时不传 `--promote`。`verified.json` 的 `promoted=false` 只供验收，不能用于生产。正式标签工作流优先按[持久回退基线](#持久回退基线)的受保护摘要读取历史 `verified.json`，未指定归档时使用受保护的 `EAGLE_PREVIOUS_RUN_ID`。两条路径都要验证 `EAGLE_PREVIOUS_SHA256` 并保留四个回退镜像。缺少真实回退目标时停止推广。
2. 受控推广传入 `--previous /path/to/verified.json --promote`。验收启用 `EAGLE_RELIABILITY`，重拉核对四个上版镜像，分别实跑单体及 Auth、System 回退。核对本批 XML、实际镜像 ID、每个迁移文件哈希、读写和退出后样本、混合负载、文件恢复、20 笔已确认写入零丢失及 300 秒内恢复。仅完整推广后原子写出当前批次的成功清单。验证环境仅有实例退出证据。推广中断时旧清单及其摘要继续有效，不按标签重组版本。
3. 生产签收针对选定的 `lite`、`ha` 或 `services`。发布控制方核对原始报告与生产验收标准后，在受控目录放置 `verified.json`、同批次的 `junit/` 和 `approval.json`。后者字段为 `approved=true`、`mode`、`reviewer`、`approved_at`、`expires_at`、`verified_sha256`。时间均为 Unix 秒，摘要均为文件原始字节的 SHA-256 小写十六进制。由独立受保护渠道向部署作业注入 `EAGLE_APPROVAL_SHA256`，只允许绑定已批准的 `approval.json`。禁止从待部署目录自行提取这个信任根。默认候选证据自验收开始起 24 小时有效，过期后需重新验收。历史镜像作为回退测试输入时不受此窗口限制。
4. `ha` 与 `services` 另需 `approval.json` 的 `external` 映射，键为 `P1-07` 和 `P1-13`，值分别是同目录 `P1-07.json` 和 `P1-13.json` 的文件摘要。每份签收记录必须包含相应的 `item`、`mode`、`verified_sha256`、`reviewer`、`evidence_uri` 与 `accepted=true`。签收人独立检查外部证据，脚本只验证签收绑定。计划或本机模拟输出无法代替跨主机签收。
5. 使用[Compose](../../eagle-services/docs/production-compose.md)或 [Helm](../helm/README.md) 入口。`admission.py` 在候选版本仓库根目录执行，检查迁移和报告，输出部署所需镜像或核对实际运行实例。部署前先核对清单，部署后在每台主机或目标集群执行运行核对，再允许接入流量。单体 Docker 检查约定容器名 `eagle-monolith` 并要求健康检查。保留可回退的已批准版本，超出签收窗口时由发布控制方重新组织验收。

### 离线复核 JUnit

从同一候选制品下载 `verified.json` 和旁边的 `junit/`，保留四个任务的目录结构。单独从受保护渠道取得清单 SHA-256，运行以下命令。复核过程不读取构建机的测试目录、不连接 Docker 或镜像仓库。

```bash
python3 -B deploy/release/review_reports.py /path/to/downloaded-run --sha256 "$TRUSTED_VERIFIED_SHA256"
```

`reports.<任务>.files` 记录 runner 端源 XML 的摘要，`junit.<任务>` 记录脱敏 XML 的实际字节摘要。脱敏版保留用例类、用例名称、耗时、原始计数、本批次的镜像运行和回退标记及白名单指标，剔除系统属性、主机、异常正文和其他标准输出。签收方可复算下载件及其结论，不能从脱敏件还原原始日志。任一报告缺失、跨批次、替换、增加文件或复算结论不同均拒绝。制品有效期内应一起移交留存。旧候选没有这套证据时须重新验收才能用于新部署，历史回退镜像沿用专用回退流程。

### Kubernetes 签收下限

三种规格的 `helm-values`、`kubernetes` 操作还会读取受同一摘要保护的 `approval.json` 中的 `kubernetes` 对象。下方是三服务的字段示例。每个服务分别登记最少 Ready 副本数和最少独立主机数。根据现场容量验收提高下限，两个值须为整数且 `minReplicas >= minNodes >= 2`。

```json
{
  "kubernetes": {
    "gateway": {"minReplicas": 2, "minNodes": 2},
    "databases": {
      "main": {"host": "pg.internal", "port": 5432, "limit": 100, "reserved": 20, "background": 0}
    },
    "auth": {"minReplicas": 2, "minNodes": 2, "maxReplicas": 2, "rollingExtra": 0,
             "pool": 20, "cluster": "main", "database": "auth"},
    "system": {"minReplicas": 2, "minNodes": 2, "maxReplicas": 2, "rollingExtra": 0,
               "pool": 20, "cluster": "main", "database": "system"}
  }
}
```

每个 PostgreSQL 实例只登记一个规范端点。同一实例上的逻辑库共用 `cluster`，独立实例分开核算。签收人须核实 DNS 别名与实际实例归属。每个实例须满足 `reserved + background + Σ((maxReplicas + rollingExtra) × pool) ≤ limit`。上例刚好用完 100，任一服务新增一个副本都需要重新签收。固定副本不挂 HPA，弹性副本须绑定一个上下限一致的 HPA，RollingUpdate 使用整型 maxSurge。旧签收需补齐并重新批准，部署与回退共用此门禁。

凭据使用 extraEnv 下逐键 secretKeyRef，签收后的 Auth 和 System 禁止 extraEnvFrom 整体导入。由签收值生成 DB_HOST、DB_PORT、DB_NAME、DB_POOL_MAX。部署完成后核对 Deployment、当前 ReplicaSet、每个 Pod、HPA 及每个 Pod 管理端口的 `hikaricp_connections_max`。复核身份需在目标命名空间具备受控的 pods/proxy GET 权限。缺指标、多池、覆盖来源不清或实测不符均拒收。现场容量与故障验收仍按 R06 执行。

### 单体签收

单体在目标运行环境下只登记 `monolith`。以下是 `approval.json` 的局部示例，分别用于单副本和弹性单体。已有签收包须补齐并重新签收。高可用规格仍需两份外部见证。

```json
{"mode":"lite","kubernetes":{"monolith":{"minReplicas":1,"minNodes":1,"maxReplicas":1,"pool":20,"allocated":20,"rollingExtra":0,"storageBinding":"eagle-files-pvc"}}}
```

```json
{"mode":"ha","kubernetes":{"monolith":{"minReplicas":2,"minNodes":2,"maxReplicas":4,"pool":20,"allocated":100,"rollingExtra":1,"storageBinding":"eagle-files-store"}}}
```

- 固定部署的上下限相等。HA 要求至少两个独立节点，弹性时按 HPA 上限声明副本。连接分配 `allocated` 至少为 `pool × (maxReplicas + rollingExtra)`，还应在库侧另留终止中连接、运维和其他使用方的容量。示例把上限从 4 提到 5 时分配须随之提高到至少 120。
- Kubernetes 的 `storageBinding` 指 Lite 既有 PVC 或 HA 共享对象存储 Secret，详见 [Helm 部署](../helm/README.md#单体部署)。Lite 固定 1 副本、1 节点、0 滚动增量，采用 Recreate。
- Docker 把上例的 `kubernetes` 改为 `docker`，仅接受固定副本。`storageBinding` 是 Lite 实际命名卷名或 HA 实际桶名。将 `compose-env` 输出的环境变量显式传入单体，镜像按生成的仓库与摘要组合，Lite 把 `MONOLITH_VOLUME` 指定的卷可写挂载到 `/data/eagle/storage`。HA 另由受保护配置注入同一 MinIO 地址和凭据。逐机执行 `docker` 核验，每次只证明该机的容器，主机数和跨机读写仍需现场核实。
- 生成值包含生产 Profile、规格、池上限、连接分配、滚动增量、固定副本数或最大副本数和存储类型。启动时将声明与实际生效的配置和 Hikari 池核对。未接入签收的旧启动入口保留兼容行为，不能通过这里的生产准入。

## 运行要求

- 精简单体将命名卷挂到 `/data/eagle/storage`，保留持久化数据库、Redis 和签名密钥。多副本单体显式设置 `EAGLE_DEPLOYMENT_REPLICAS` 为副本数，自动扩缩时填上限。配置默认值 1 只适用于单副本，应用无法自行发现未声明的副本。多副本单体和独立 System 的生产配置都须选择 `EAGLE_STORAGE_TYPE=minio` 并共享桶、端点与凭据。
- 关键状态使用持久化 Redis，配置 `noeviction`、`appendonly yes`、`appendfsync always`。监控可用内存、拒写、磁盘延迟和 AOF 错误。容量不足时扩容或分离缓存，避免淘汰撤销和幂等记录。不同持久化策略须重新验收。Redis 无法确认时，关键操作失败，调用方需保留业务键并核对结果后重试。
- 回退后再升级须按 [Auth 会话签收步骤](../../eagle-services/eagle-auth-service/README.md#回退再升级签收) 记录旧写入端退出、回填代次、双范围抽查、撤销与其他会话存活结果。Lite 回退验收使用上版镜像实际签发令牌，独占窗口结束后逐项核对，任何一步失败阻断回退读写签收。HA 与三服务部署仍需在现场核对全部写入端和真实实例。
- 上线前按[可接流告警](../verification/README.md#可接流告警)对齐部署实例、管理地址和抓取清单并运行 `--check`。现场核对独立主机故障域。
- Auth 与单体运行 PostgreSQL 16 迁移。新增 `oauth2_authorization.eagle_access_jti` 关联当前访问令牌和授权记录。升级前核对历史会话的令牌元数据，缺失有效标识的旧会话需单独复核并安排重新登录。回退旧应用期间不能假定新撤权语义仍然成立。

## 账号事件纠正与重放

1. 在事件源的 Auth 库或单体库查明记录 ID、事件 ID 和账号键。核对失败原因、必要路由、源账号状态和目标用户。微服务还需核对 System 的待处理死信，发送端的 `COMPLETED` 只代表已发送。保留失败现场，禁止把载荷或联系方式填入工单原因。
2. 仅授权的数据库操作员在独立会话调用[重放函数](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612160002__account_event_replay.sql)。函数已撤销 PUBLIC 执行权限，使用调用方权限。由数据库管理员按职责分配执行和必要的表权限。下列参数使用 psql 安全引用，工单复试沿用同一操作 UUID。

```sql
SELECT eagle_replay_account_event(:'operation_id'::uuid, :'record_id', :'event_id', :'reason');
```

3. 返回真表示已在同一事务登记审计并重新排队。函数仅接受匹配的注册和注销事件，从稳定账号键和权威账号记录补齐字段，拒绝身份冲突和重复操作。返回假或执行失败时停止并复核，避免更换操作 ID 绕过重复检查。
4. 用 `eagle_account_event_replay` 核对操作员、原因、原状态及原载荷摘要。检查原 Outbox 完成，注册后目标用户恰好一个，注销后为零。微服务按原事件 ID 人工复核下游死信并按制度结案，源库函数不会清除下游记录。

### 同提交专项证据

CI 与正式候选调用同一份 [专项清单](quality.py)。标签流水线先验证模板、密钥扫描和构建，再在候选运行中执行分级覆盖率、Redis 兼容、规则与事件清单、验收和发布脚本测试、工作流、Compose 和 Helm 检查。正式推广始终在当前签出执行这些专项，手动 GitHub Actions 演练也执行。离线的本机非推广构建保留原有行为。

- `build/candidate/<运行标识>/quality/checks.json` 保存检查命令、提交、随机运行标识、结果和各项日志的 SHA-256。任何命令失败立即中止。取消或中断留下的片段不能进入推广。
- 从实际暂存的四个 JAR 计算摘要，专项前后必须相同。镜像构建使用临时上下文中的副本，按副本重新计算摘要。`manifest.json` 和 `verified.json` 记录专项及整体摘要，推广前复算日志摘要，按 JAR、候选镜像和各模式运行回执逐一核对。
- 故障组、上一版回退、运行实例与外部审批仍分别校验。历史清单可按原受控摘要作为回退输入。新生产签收只接受含完整专项证据的清单，旧清单不能直接作为新候选放行。

## 持久回退基线

在 GitHub 配置 `production-release` 受保护环境，限定受保护版本标签并要求发布审批。审批人从独立的变更记录核对旧版本、Git 提交、四个镜像摘要和原始推广清单的 SHA-256，设置环境变量 `EAGLE_PREVIOUS_SHA256`。首个基线使用既有正式推广记录，审批后对已核对的原件执行 `python3 -B deploy/release/archive.py retain ghcr.io/OWNER verified.json --sha OLD_COMMIT`，核对回读摘要后保存归档摘要。尚无历史版本时先按组织的首次投产流程独立验收并审批归档，禁止把试运行的 `promoted=false` 改成真，标签工作流没有免回退开关。

工作流每次正式推广后把四个原摘要另挂 `rollback-<清单哈希>` 标签，清单单独保存到同组织 `eagle-release-archive` 仓库并按摘要回读。五个仓库须独立于 Actions 制品设置保留与备份，禁止清理仍在服、可回退或有审计保留要求的版本。归档失败不得签收，保留原基线，恢复后对已推广的原件补做留存。发布摘要中的两个值需经复核后更新到下一轮环境。

- 已设置 `EAGLE_PREVIOUS_ARCHIVE_DIGEST=sha256:…` 时，标签流水线直接按该不可变摘要读取归档，即使 Actions 运行制品已过 30 天也不依赖它。未设置时才按 `EAGLE_PREVIOUS_RUN_ID` 获取唯一清单。任何一路失败都停止，不自动改信其他来源。
- 读取归档不运行归档镜像。两条路径都走 `load_previous`，检查独立受信摘要、推广状态、版本和提交差异、同仓库四个摘要、OCI 标签和 ID，然后按原有门禁实跑回退写入与当前版本读取。手动派发仅供隔离验收。

### 归档回退的独立签收

新部署继续用原有 24 小时候选门禁。过期归档只允许回退到在役清单的 `previous`。回退不重打标签、不重新构建目标镜像、不执行数据库降级。摘流后暂停写入，先保存在役清单、迁移记录、未完成事件及对象清单。恢复前确认旧应用能读写当前 Schema，不兼容时停止回退。

1. 在隔离环境按归档流程取回目标 `verified.json` 和四个镜像，使用独立发布记录中的 `EAGLE_PREVIOUS_SHA256`。在**在役版本**的源码目录执行 `python3 -B deploy/release/rehearse_rollback.py verified.json lite`，按需要选 `ha` 或 `services`。脚本检查本机镜像的仓储摘要、配置 ID、提交及版本标签。Lite 会恢复临时数据库并停当前、启上版、写入、停上版、重启当前后复查。HA 和三服务的本机兼容演练使用临时上版实例，不能代替实际入口和跨主机切换。正式复验需提供在役四个 `EAGLE_IMAGE_*`、`EAGLE_ID_*` 及 `EAGLE_CANDIDATE_SHA`，使用适用规格的隔离环境补齐真实拓扑、积压事件处理和切换证据。
2. 将在役原件 `deployed.json`、目标原件 `verified.json` 放在专用签收目录。在 `rollback-evidence.json` 中写入 `source_sha256`、`target_sha256`、`mode`、`started`、`finished`、与在役原件一致的 `migrations`、与签收一致的 `topology`（复制目标 `kubernetes` 或单体 `docker` 对象，Lite 同样绑定存储与容量）和 `checks`。所有时间为 Unix 秒。复验开始后 24 小时内生效。
3. `checks` 必须有 `current_data`、`migration`、`pending_events`、`topology`、`return_to_current` 五项。每项为包含 `passed=true`、`evidence_uri` 和 `sha256` 的对象，摘要绑定同目录的 `rollback-<项名>.log` 脱敏原始证据。复核人逐项核对授权、已确认写入、待办无丢失或重复、迁移兼容、流量拓扑和回切结果。工具只核验材料绑定，不替复核人认定现场结果。
4. 独立签收 `rollback.json` 必须包含 `purpose=rollback`、`approved=true`、`reviewer`、`mode`、`approved_at`、`expires_at`、在役 `source_sha256`、目标 `verified_sha256` 和复验 `evidence_sha256`。签收窗口最多一小时。单体必须且只能声明一个部署目标。高可用规格还需 `external` 和绑定目标摘要的两份跨主机见证。由受保护的部署记录下发 `EAGLE_DEPLOYED_SHA256`，独立审批方下发 `EAGLE_ROLLBACK_SHA256`，均不得从待验目录自取。
5. 执行 `python3 -B deploy/release/admission.py rollback.json lite compose-env --rollback` 生成原摘要引用，或对相应规格使用 `helm-values --service <名称> --rollback`。切回后仍在同一窗口内执行 `docker --rollback` 或 `kubernetes --namespace <命名空间> --rollback` 子命令核对实例，复核业务读写和待办后才恢复接流。任一证据失效、规格改变或窗口结束均重新签收。普通批准文件与回退文件不能互换。
