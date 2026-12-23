# 本机可靠性与启动观测

从仓库根目录执行。测试新建临时容器、网络、卷和合成租户，只对本轮资源暂停 Redis、停止服务组、注入约束或恢复快照。先确认 Docker context 指向本机独占的测试引擎。不要传入生产连接、运行口令、共享环境路径或外部通知地址。脚本需要 JDK 25、Docker、Python 3、Gradle Wrapper 和可用的镜像。容器规格与主机保障的边界见[验收记录](../../docs/architecture/verification/2026-12-17-P1.md)。

## 关键分支回归

先执行全量默认测试。按 `--tests` 筛选后的 JaCoCo XML 只覆盖选中的用例，不能用来更新基线。

```sh
./gradlew build jacocoTestCoverageVerification stageBootJar
python3 -B deploy/verification/coverage_tiers.py --check
python3 -B deploy/verification/redis_compat.py
```

[分级脚本](coverage_tiers.py)写出 `build/reports/coverage-tiers.md`。CI 在 Gradle 的模块指令和领域包分支检查之后，同时对照[固定下限](coverage-floor.json)和[上次签收的计数](coverage-baseline.json)逐文件校验安全关键、核心领域、应用服务和列明的关键适配器。已有文件的覆盖比例不得下降。新增文件或净增分支的命中率，安全关键和核心领域至少 85%，其余至少 75%。比较采用未取整计数，净增命中按新旧总命中数之差计算，无法单独识别同一文件内等量替换的分支。文件消失、改名、取消全部分支或改变排除项时，人工核对源码及 XML 后随变更审查基线。禁止用删测试、加排除或自动覆盖基线消除异常。

固定下限保留 `d88f572c` 的 68 个文件。上次签收为 `917ae27f` 的 69 个文件，含 RedisBlacklistCacheStore。先检查签收计数自身不低于固定下限，再将本次完整 XML 分别与两者比较。只允许人工审查后使用已验收版本的计数推进对照，禁止从待测构建写回。

## 站内信已读并发

逐个执行 `:eagle-services:eagle-smoke-test:liteSelectionAuditProbe`、`haSelectionAuditProbe`、`servicesSelectionAuditProbe`（后二者使用同一任务前缀）。等待两个 PostgreSQL 后端进入锁等待后放行，检查单条与单条、单条与全部的两个顺序、串行重试、版本、未读数及跨收件人和跨租户隔离。HA 和三服务使用两副本，Lite 使用单副本双连接。多租户冒烟也执行相同断言。

## 生产消息通道

`python3 -B deploy/verification/catalog.py` 核对源码与清单。System 默认测试 `ProductionMessageRoutesTest` 用 prod 上下文扫描实际监听器，按消息类、前缀交换机、路由键、完整队列与 DLQ 逐一核对。独立运行 `python3 -B deploy/verification/route_mutations.py` 在临时副本分别注释建档消费者或死信监听器的组件注解，或加上仅 local 生效的条件。先验正常，四次须由对应的监听器缺失断言拒绝，最后还原再验正常。编译失败、环境错误和测试跳过均不能作为反例通过。执行 `./gradlew --offline verifyProjectTemplate` 后，在换名工程根目录重复上述两个 Python 命令。

## Redis 版本兼容性

上面的静态检查读取四个 `build/docker/application.jar`。Auth、System、单体要求 Redisson 4.8.0、`redisson-spring-data-41` 4.8.0 和 Spring Data Redis 4.2.0，Gateway 只带 Spring Data Redis。业务类及内嵌 Eagle 模块的字节码出现 `jsonCommands` 即拒绝，包含同名字符串时也需审查。反射拼接、第三方库内部动态调用仍须单独评审。

变更依赖、缓存契约或启用新 API 前，在独占的本机 Docker 上验证可信制品。需要 Python 3.11+、JDK 25、已缓存的 `redis:8.6.1-alpine` 和本机 Unix socket。`PREVIOUS_JAR` 指向上版实际单体包，默认候选来自刚才的构建。脚本会执行两个包里的代码，不能传入来源不明的文件。

```sh
python3 -B deploy/verification/redis_compat.py --previous "$PREVIOUS_JAR"
```

[双进程探针](RedisCompatibilityProbe.java)从制品加载各自的类、配置和依赖，在专用回环 Redis 中轮流写入和读取 JSON 快照、字典单查与批查、带认证主体的 Spring Session、Lua 限流窗口、JTI 撤权和租户游标。验证 Redisson 的 JSON 命令仍缺实现，保留序列化后普通读写。适配器变化时先复核该断言和依赖清单，再验证新命令、失败处理与回退。仅静态检查通过不足以放行升级。

滚动失败时禁止并行切流。历史 v2 与 v3 游标键不共享。使用 `--mode drained` 可单独模拟已停止写入的切换和回退，探针仅删除临时用户的 v2/v3 键，用已知持久值重建。此模式不授予滚动兼容结论。现场须先冻结相关写入、摘除写旧键的实例、核对数据库游标、按租户和用户精确清理派生键，再通过实际查询回源并核对列表与未读数后恢复流量。回退执行同一顺序。不得清空 Redis 或删除会话和撤权数据。

## 运行和收集

```sh
mkdir -p build/p1
python3 -B deploy/verification/catalog.py
python3 -B -m unittest discover -s deploy/verification
python3 -B -m unittest discover -s deploy/release
python3 -B deploy/compose/verify.py
python3 -B deploy/compose/test_verify.py
./gradlew build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check :eagle-services:eagle-smoke-test:failureSmokeTest
python3 -B deploy/verification/recovery.py > build/p1/recovery.json
python3 -B deploy/verification/telemetry.py > build/p1/telemetry.json
python3 -B deploy/verification/reliability.py docs/architecture/verification/2026-12-16-RC1-verified.json lite ha services --full
python3 -B deploy/verification/evidence.py build/p1/recovery.json build/p1/telemetry.json > build/p1/p1.json
```

每步均须退出 0，整套报告应来自同一份代码和本轮运行。在下一次同名任务覆盖 XML 前保存摘要。只用明确可信的上一版清单和镜像。脚本核对本地镜像 ID、revision 和摘要引用，历史注册表不可用且无缓存时会拒绝演练。可选 `--offline` 使用 Gradle 本机缓存，`EAGLE_SMOKE_MINIO_IMAGE` 指定兼容的测试镜像（恢复脚本要求镜像自带 mc 命令）。省略 `--full` 仅复查选定模式的多租户用例，不得用局部报告作整套验收。脚本不会提升候选或执行远端发布。

- `lite` 在同一持久卷上停进程、重启和回退。`ha` 使用双单体副本和共享 MinIO。`services` 启动两组 Gateway、Auth、System，运行中检查注册与实际路由。容量验收同时核对所有应用连接池和 PostgreSQL 上限。
- 配额测试始终并发提交 B 租户超额请求与 A 租户读写，按最近秩计算分位数，预期拒绝单列。文件补偿测试只在临时数据库注入约束，缩短扫描周期，并推进失败租约时间，避免等待完整的生产周期。
- 依赖预算用例把连接与读超时分别调至 500、800 毫秒，慢响应延迟 3500 毫秒。测试计数器来自下游。生产默认值应单独核对，不能把本次缩短的超时当作生产配置。
- `recovery.py` 在无外网容器中从迁移建立历史数据，验证回填事务回滚、查询权限、重放及归档。冻结合成写入后获取两库自定义格式备份、Redis RDB、本地 tar 和 MinIO 对象，故意写入恢复点后的哨兵。恢复到新实例并逐项核对摘要、文件、账号状态和撤销事实，最后试写。[逐表核对范围](#v01-恢复数据范围与切流前检查)包括身份、授权、投递、审计和可重建状态。29 项反例包含 5 份实际缺行备份、10 项身份与版本同数量错值（含邀请换租户）、原有 14 项消息和文件异常。负向事务均回滚。Lite 另用原账号核对站内信和公告未读，重复提交同一重放工单，确认档案和审计均只生成一次。按进程单调时钟计时，内存中转备份，退出即销毁。生产须另行验证加密备份落盘、留存、传输、一致点、密钥恢复和全站引流。
- `telemetry.py` 使用 Docker 内部网络，本地模拟两个采集目标和通知接收器。执行真实规则，保留失联 1 分钟与高延迟 3 分钟的持续条件。采集、计算改为 2 秒，速率窗口缩为 20 秒。核对副本失联、就绪降级及高延迟的触发与恢复回执，不接触真实值班人。

## 上线前监控接入

Prometheus 读取 `eagle-services/observability/prometheus/targets/*.json`。默认文件仅描述一组三服务，需按安装规格替换。使用每个副本可达的**独立内网管理地址**，不要把同一负载均衡地址重复登记。单体任务使用 `eagle-monolith` 与 `monolith` 标签。例子中使用内部 DNS 占位名。

```json
[
  {"targets":["app-a:18080","app-b:18080"],"labels":{"job":"eagle-monolith","service":"monolith"}}
]
```

保留不可达副本的登记才能触发失联规则。核对 `count by (job) (up{job=~"eagle-.+"})` 与目标数，再检查 up 的实际值、HTTP 直方图和实例标签。默认通知由 Grafana 维护。采用 Alertmanager 时，单独在 `receivers/alertmanagers.json` 中填入内网目标数组，例如 `[{"targets":["alertmanager:9093"]}]`，接收端开启恢复通知。避免两个系统对同一事件重复通知。未配置接收器时规则评估本身无法证明通知已送达。

### 可接流告警

部署 [可用性探针](../../eagle-services/observability/prometheus/availability.py) 时，同步维护 `targets/*.json` 和独立的 [安装清单](../../eagle-services/observability/prometheus/availability.json)。清单里的 `entry` 指向用户实际访问的业务入口，使用负载均衡域名和正确证书。探针读取公开的 `/oauth2/jwks` 并校验响应结构。每个 `management` 地址指向单个副本的管理端口，按 `/actuator/health/readiness` 的 HTTP 200 和 `UP` 判定。探针只在监控网络开放 `9095/metrics`，没有运行时 URL 参数。生产环境应部署在独立于受监控应用机的故障域。

| profile | 服务标签 | 最少副本 |
|---|---|---|
| `lite` | `monolith` | 1 |
| `ha` | `monolith` | 2 |
| `services` | `gateway-server`、`auth`、`system` | 每组 2 |

上线前从独立部署记录生成 `deployed.json`。每行含 `service`、稳定唯一的 `instance` 和单副本管理 `url`。Compose 对照在役容器 ID 与网络别名逐个登记，只有在一个地址唯一对应一个副本时才允许沿用默认 `instance=host:port`。Kubernetes 可以从本安装的 PodList 快照生成记录，保留未就绪 Pod，使用 UID 作为 `instance`。以下在准备目录执行，先核对快照只含本安装的 Pod。

```bash
python3 "$PROBE" --pods < pods.json > deployed.json
python3 "$PROBE" --check .
```

`PROBE` 指向仓库的 `eagle-services/observability/prometheus/availability.py`。Pod 快照按仓库 Helm 标签和 HTTP 管理端口生成地址。每个 UID 单列一个抓取目标，`labels.instance` 填 UID。每次替换副本重新生成并核对。不要从探针配置反向复制部署记录。实例短时失联时保留登记。运行时三份清单的服务、实例、规范化地址不一致即返回 503。默认端口、主机大小写和等价 IP 写法不能重复登记，DNS 别名背后是否同一实例还须对照部署标识。检查实际 Prometheus 目标和告警接收端回执，保留主机归属证据。

清单中的地址更多时按配置数量验收。仓库默认示例只列本机的一组三服务，未补足副本会触发告警。高可用单体示例如下，模板中的地址需要替换。

```json
{
  "profile": "ha",
  "entry": "https://entry.example.invalid",
  "management": {"monolith": ["http://app-a:18080", "http://app-b:18080"]}
}
```

- `EagleReadyDegraded` 表示部分副本不可用。降至零时改为 `EagleReadyUnavailable` 严重告警。前一条关闭只表示退出降级区间，需核对就绪数与入口才可宣告恢复。
- `EagleEntryUnavailable` 与 `EagleTargetsMissing` 分别检查业务入口和抓取目标数量。就绪、入口和目标缺失持续 15 秒触发，探针或清单自身不可用持续 30 秒触发 `EagleAvailabilityProbeDown`。Prometheus 自身停机需要独立监控。
- `python3 -B deploy/verification/telemetry.py --availability` 使用内网合成副本和真实 Prometheus、Alertmanager 接收回执，覆盖三种安装规格。演练采集和求值周期为 2 秒，生产默认 15 秒，告警持续时长不变。无参数运行检查停进程与 P99 延迟。所有通知只投递到演练网络内部接收端。

## 跨主机复验

[执行手册与逐轮证据单](host-drill.md) · [计划样例](host-drill.example.json) · [入口采样器](host_drill.py)。默认仅离线预检。P1-07、P1-13 的现场结论需要独立主机与监控证据。

仅在可独占、可停机、已获授权的双机环境演练。分别部署双单体和两组三服务，保留独立数据库、Redis、共享存储及实际入口。冻结版本、实例地址、主机配额、流量模型与基础设施余量。用混合租户负载建立基线，保存已确认写入的业务键清单、文件摘要与会话。

从主机退出开始计时，经真实入口确认摘流、旧会话、文件读取、新文件和新写入，检查已确认业务键零缺失。恢复须不超过 300 秒。持续核对剩余副本读写分位、错误率、连接等待、嵌套事务和告警回执。恢复主机后复查重新注册及积压收敛，附原始时间序列与对账记录。完成前保留 P1-07 和 P1-13 待验。

## P3 的复核入口

业务触发依据与重新评估条件见[技术债清单](../../docs/architecture/Eagle-Cloud-技术债清单.md)。这里采集已支持的 JVM 方案和共享存储的对照数据。复跑前确认 Docker 指向本机。所有服务使用合成凭据与独立测试网络，不在生产环境执行。

```sh
set -e
mkdir -p build/p3
export EAGLE_P3_RUN="$(python3 -c 'import uuid; print(uuid.uuid4().hex)')"
export EAGLE_SMOKE_MINIO_IMAGE=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z
suite='*MultiTenancySmokeTest.shouldEnforceEndToEndMultiTenancyAcrossContainers'
./gradlew --offline --max-workers=2 "-PeagleSmokeMinioImage=$EAGLE_SMOKE_MINIO_IMAGE" \
  build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check \
  :eagle-services:eagle-smoke-test:monolithSmokeTest --tests "$suite" \
  :eagle-services:eagle-smoke-test:monolithHaSmokeTest --tests "$suite" \
  :eagle-services:eagle-smoke-test:smokeTest --tests "$suite"
python3 -B deploy/verification/startup.py "$EAGLE_P3_RUN" > "build/p3/startup-$EAGLE_P3_RUN.json"
python3 -B deploy/verification/recovery.py > "build/p3/recovery-$EAGLE_P3_RUN.json"
python3 -B deploy/verification/catalog.py
python3 -B deploy/verification/rules.py
python3 -B -m unittest discover -s deploy/verification
unset EAGLE_P3_RUN
```

Gradle 需提前缓存依赖。上面只选取一条端到端用例在三种规格上复跑，不能据此签收完整发布套件。测试报告会覆盖同名任务的旧结果。仅采集本轮批号，任一规格缺失服务、批号不符、重复采样、存在失败或跳过用例，汇总均报错。未设置 `EAGLE_P3_RUN` 时常规回归不执行采样。

- `ready_ms` 从本机 Docker 引擎报告的首容器启动时间算到现有健康等待成功。基础依赖已就绪，使用新进程和空业务库，含初始化、迁移和探测开销。三服务分别计时，按 System、Auth、Gateway 启动。主机与引擎时钟须一致。
- `rss_kib` 和 `peak_rss_kib` 分别取该时点容器内 Java 主进程的 VmRSS 与 VmHWM。内存单位为 KiB，不代表整台主机、容器所有进程、Java 堆上限或业务满载内存。比较不同方案前应固定资源、JVM 参数、数据规模和启动并发，重复取样。
- `monolith_file_recovery_ms` 来自单体用例的 A08 行，并用于区分精简单体和高可用单体。计时从调用停止写入实例到原文件校验和新文件读写完成，包含停机开销，精简版还包括重启时间。两种规格的报告对调、记录缺失或超出 300 秒均拒收。未覆盖真实主机故障。
- 恢复演练在两个租户下用同一账号放置同名同大小、内容不同的文件，按恢复后的成员和对象键读取本地文件与 MinIO。`tenant_file_sha256` 保存逐租户摘要，`file_sha256` 延续原 blue 文件字段。按全库恢复核对，未提供单租户时间点恢复。

## V03–V06 回归

- 三种规格的多租户冒烟在 60 秒内 A→B→A，检查被拒切换、密码错误、重复查询、重新登录以及本人退出和工作人员强退的请求与操作人。单独定位使用 `./gradlew :eagle-services:eagle-smoke-test:liteSelectionAuditProbe`，同路径还有 `haSelectionAuditProbe` 和 `servicesSelectionAuditProbe`。每项独立建库，额外验证停用最近租户后只从可用成员中选择。独立检查不计入整批候选。
- `python3 -B deploy/verification/recovery.py` 从迁移建库，复核确认顺序、重试、受限视图、失败分类、提交、回滚、归档与恢复。备份包括 Auth 选择顺序序列和 System 值班授权。恢复后核实目标环境角色及授权范围，收回过期许可后再开放查询。
- `promtool test rules config/prometheus/eagle-outbox.test.yml` 校验时序。`python3 -B deploy/verification/telemetry.py --outbox` 仅向 Docker 隔离接收端发送积压、失败和采样异常的触发与恢复通知。

## V01 恢复数据范围与切流前检查

下表按仓库迁移所属模块列出数据维护职责。以停写完成时的源库为准，恢复库先隔离，全部库对账通过后才允许启动隔离应用做业务检查。任一项失败即终止，不把入口指向恢复库。现场另需由实际数据负责人确认恢复点和清单，由发布负责人保留原库与回退路径，完成签收。

| 维护模块 | 应恢复的表 | 依据 |
|---|---|---|
| Auth 账号与授权 | `auth_account`、`auth_tenant_selection`、`auth_blacklist`、`oauth2_client`、`oauth2_authorization`、`oauth2_authorization_consent` | 账号状态、拒绝名单、客户端、授权与同意决定重新登录和会话的合法性 |
| System 用户、角色、租户与字典 | `sys_account_lifecycle`、`sys_user`、`sys_user_role`、`sys_role`、`sys_tenant`、`sys_tenant_member`、`sys_tenant_member_role`、`sys_tenant_invitation`、`sys_dict`、`sys_dict_item` | 终态、档案、旧关联、当前授权、邀请及共享字典缺一不可，历史消息未必仍可重放 |
| Auth 事件与补偿 | `outbox_record`、`eagle_outbox_retired_record`、`event_publication`、`eagle_account_event_replay`、`auth_replayed_snapshot` | 已处理边界、未投递事件和补偿记录共同决定是否重放 |
| System 消息与文件 | `sys_operations_tenant_scope`、`sys_dead_letter`、`sys_amqp_quarantine`、`announcement`、`user_announcement_cursor`、`user_message`、`user_message_failure`、`sys_file`、`sys_pending_file_upload`、`sys_upload_recovery_log`、`sys_upload_replay` | 补偿、用户已读事实、对象元数据、待发布内容和恢复台账 |
| 两域审计、保留策略与迁移 | `eagle_audit_log`、`sys_log`、`{auth,sys}_change_{audit,archive}`、`{auth,sys}_retention_{archive,hold,policy,run}`、`flyway_schema_history` 或单体的 `flyway_schema_history_{auth,system}` | 审计连续性、冻结及清理边界、已执行迁移。单体共用的表只计算一次 |
| 两域可重新生成的运行状态 | Auth 的 `outbox_instance`、`outbox_partition`，System 的 `sys_snapshot_revision` | 冻结时仍要求完全一致。启动后由心跳、分区再平衡或版本推进更新。允许重建的是运行中的实例归属和派生缓存，禁止手工清空快照版本或重置投递进度 |

**排除范围**　`public` 普通表和分区根表零排除，包含空表、新表及历史兼容表。子分区已通过父表计入。系统目录、临时对象和其他 schema 不在本仓应用表范围。索引和普通视图由定义重建，序列由备份还原并通过后续写入抽查，不计入逐表行摘要。若引入其他 schema、外部表或物化视图，先扩展核对范围。Redis 撤销状态、卷和共享对象另用数据恢复演练验证。

[共享 SQL](recovery_inventory.sql) 要求同一恢复点、无并发写入、可完整读取所有表。作用域为 `auth`、`system` 或 `monolith`，选错库、表不可读或缺少必备表均应中断。示例在受控环境对源库和恢复库分别执行，使用已配置的连接别名，从仓库根目录运行。输出只含表名、行数和摘要。多库要在同一停写窗口完成两对核对，缺少任一清单不得继续。

```sh
set -eu
test -n "$SOURCE_SERVICE"
test -n "$RESTORED_SERVICE"
test "$SOURCE_SERVICE" != "$RESTORED_SERVICE"
work=$(mktemp -d)
printf '%s\n' "$work"
case "$SCOPE" in auth|system|monolith) ;; *) exit 1 ;; esac
for side in source restored; do
  service=$SOURCE_SERVICE
  if [ "$side" = restored ]; then service=$RESTORED_SERVICE; fi
  psql -XqAt -v ON_ERROR_STOP=1 -d "service=$service" \
    -c "SET eagle.recovery_scope='$SCOPE'" -f deploy/verification/recovery_inventory.sql > "$work/$SCOPE-$side.txt"
  test -s "$work/$SCOPE-$side.txt"
done
diff -u "$work/$SCOPE-source.txt" "$work/$SCOPE-restored.txt"
```

恢复点清单应随备份独立留存并核验来源。先确认清单对应实际目标点，禁止用故障后的现库代替历史基线。完整行按 JSONB 表达转为 UTF-8，逐行计算 SHA-256、按摘要排序，每 4096 行成块再逐表聚合，保留重复行。大库需预估全表扫描、排序、临时空间和停写预算。校验不涉及生产自动切流。

## 暂存恢复、快照与回退复验

- `python3 -B deploy/verification/recovery.py` 对真实临时 PostgreSQL、Redis、MinIO 和本地文件执行备份还原。暂存需按租户和文件 ID 匹配元数据并核验哈希、字节、发布状态、次数、租约、永久保留时间及台账。五份残缺备份分别恢复到新库，错值在回滚事务内注入。数据还原耗时不包括应用重启。
- `./gradlew :eagle-services:eagle-smoke-test:liteRecoveryProbe` 与同路径的 `haRecoveryProbe`、`servicesRecoveryProbe` 均执行停写、备份、还原到新库、核对所有表、隔离重启、旧文件下载和新读写。每次执行前用同一份已验清单设置 `EAGLE_CANDIDATE_SHA`、本批统一的 `EAGLE_CANDIDATE_RUN` 和各镜像的 `EAGLE_IMAGE_*`、`EAGLE_ID_*`。逐规格核对重启前后的 `EAGLE_CANDIDATE`、`V01_TABLE` 每表前后行数与摘要、`V01_IDENTITY` 业务断言和 `V01_RESTORE` 总毫秒数。缺项、批次或镜像不符、超时、任务非零退出都拒收。`haRecoveryProbe` 使用两个单体实例检查迟到的 Redis 回填，`servicesRecoveryProbe` 走三服务入口。三项任务在各自的一次性环境核对注册权威判定、连接池、缓存故障与普通读写分位数。只有显式指定上版镜像时才做兼容演练，见[独立签收](../release/README.md#归档回退的独立签收)。
- 公告 `read_ids` 只记录点击全部已读时可见的 ID，补录、迟提交和获得角色后首次可见的内容需要重新确认。迁移只继承旧读位内已生效、未撤回的全员公告，旧版无法还原历史角色与标签，定向信息会重新提示。停写后升级，回退到旧应用前暂停公告发布和已读操作，防止旧应用写入缺失回执。公告 `active:v2` 和字典 `v5` 读时都需按数据库代次选键。禁止跳过迁移或复用其他数据库的 Redis 空间，恢复数据库时重建相应快照。
- 文件恢复、文件指标、预约发布各占一个独立的固定延迟任务。黑名单缓存修复最多四个在途任务，满额时仍按数据库结论执行。观察 `eagle_blacklist_repair_active`、`eagle_blacklist_repair_skipped_total` 与 `eagle_blacklist_repair_failures_total`，同时核对缓存写入失败日志。

## 文件恢复告警

System 和单体从共享库定时读取已耗尽且租约到期的数量 `eagle_file_recovery_exhausted` 与最老任务年龄 `eagle_file_recovery_oldest_seconds`。采样失败保留上次结果，同时检查 `eagle_file_recovery_last_success_seconds` 和 `eagle_file_recovery_sample_failures_total`。首次未成功时最后成功时间为零、积压值未知。按安装隔离采集范围，`eagle:file_recovery:fresh` 只对最近 150 秒内成功采样的副本按服务取最大值。该阈值匹配默认每分钟一次的调度，变更周期时同步调整。抓取正常但任一副本缺失有效时间戳会触发 `EagleFileRecoverySamplingStale`。全部停更时已触发的积压告警保持，直至出现有效零值。实例失联另查可用性告警。`EagleFileRecoveryExhausted` 持续 15 秒触发，清零后保留 2 分钟以容忍滚动重启。

生产需接通 Alertmanager。配置 Prometheus 的 `receivers/alertmanagers.json`，把[专用示例](../../eagle-services/observability/prometheus/file-recovery.alertmanager.yml)中的子路由和接收器合并到现有配置，保留其他告警的根路由。此示例的 `other-rules` 不发送通知。按 `alertname` 和 `service` 分组，保留初次等待 10 秒、分组间隔 30 秒、持续故障每 4 小时提醒及 `send_resolved`。通过只读挂载 `/run/secrets/file-recovery-url` 提供接收地址，单次超时 5 秒。由 Alertmanager 重试临时失败，接收端需按组和状态幂等处理超时后的重投。上线前用测试接收器核对一组告警和恢复，再接入值班渠道。

执行 `python3 -B deploy/verification/telemetry.py --files` 在本地隔离网络验证 503、超时、持久积压、两副本陆续重启、逐一停止采样、全部停更、单一新鲜零值及最终恢复。演练缩短时序，通知不含文件、凭据或租户信息。

## 成员规模与生成服务验证

在仓库根目录以 JDK 25 和本机 Docker 运行。两项分别使用一次性容器，测量延迟时避免同时启动其他负载。

```bash
./gradlew :eagle-services:eagle-system-service:stageBootJar
python3 -B deploy/verification/membership.py

./gradlew verifyServiceTemplate
python3 -B deploy/verification/service_discovery.py
python3 -B deploy/verification/service_discovery.py --readiness
```

成员诊断从 System 包加载实际适配器，在历史库装载合成数据，应用全部迁移后对比千、万、十万成员。输出页内传递的键数、语句占位符数、当前线程累计分配字节及小租户查询 P95，完整执行计划保存在 `build/reports/membership-plans.log`。分配字节不代表存活堆大小。服务探针分别验证两份生成包的 Consul 注册、异常重启、双副本扩容与摘除。使用 `--readiness` 时独立检查就绪和存活。最小样例不启动数据库，JPA 样例停启本轮创建的 PostgreSQL，检查就绪按 200、503、200 变化且存活始终为 200。
