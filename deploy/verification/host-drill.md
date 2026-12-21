# P1-07 和 P1-13 跨主机演练

[生产验收标准](../../docs/architecture/Eagle-Cloud-生产验收标准.md) · [双机部署](../../eagle-services/docs/production-compose.md) · [入口采样器](host_drill.py) · [计划样例](host-drill.example.json)

## 先选演练范围

只在有维护窗口、可停机且可独占的测试主机上实采。值守人员掌握独立控制台和恢复路径。测试驱动机、证据存储、负载均衡与中间件均须在故障范围外。每次只退出一台。禁止将两套不同环境拼成一套，禁止用同一主机的容器、Docker 上下文名称或停止服务进程证明主机退出。脚本不执行 SSH、部署、停机或清理。

| 安装规格 | 运行轮次 | 应用布局 | 要回答的问题 |
|---|---|---|---|
| lite 精简单体 | 单机容量 | A 运行单体，保留本地持久卷 | 负载及资源基线，不计入主机退出 |
| ha 高可用单体 | A 退出、恢复，另起一轮 B 退出、恢复 | 每台一份单体，共用数据库、Redis、MinIO、签名材料和 issuer | 旧会话、文件、业务写入在另一台可用 |
| services 三服务 | 与 ha 相同的两个方向 | 每台一套 Gateway、Auth、System，外部及内部入口、共享中间件与 Consul 在两机之外 | 入口摘流、服务发现、旧会话及剩余容量 |

各规格独立安装、使用相同业务契约。先按[发布手册](../release/README.md)冻结候选清单和镜像摘要。单体参考[部署说明](../../eagle-services/eagle-monolith-service/README.md)，高可用使用 `EAGLE_DEPLOYMENT_REPLICAS=2`、`EAGLE_STORAGE_TYPE=minio`。三服务逐机核对 Compose、Consul 注册地址、内部 Auth 入口及路由。负载均衡按各机管理口 readiness 摘流。对比每台实际镜像与清单，确认两台确实都承接业务流量。

## 只读预检

从仓库根目录运行。默认命令只读取文件，无需 Docker、网络或凭据。用历史 RC1 清单演示格式，不以此选择演练版本。

```sh
set -eu
tool=deploy/verification/host_drill.py
plan=deploy/verification/host-drill.example.json
manifest=docs/architecture/verification/2026-12-16-RC1-verified.json
python3 -B "$tool" "$plan" --manifest "$manifest" --mode lite
for mode in ha services; do
  for host in A B; do
    python3 -B "$tool" "$plan" --manifest "$manifest" --mode "$mode" --exit-host "$host"
  done
done
python3 -B -m unittest discover -s deploy/verification -p test_host_drill.py
```

预检只验证计划形状、候选摘要格式和预算算术。`offline_plan_only` 不代表设备、网络、签名、容量或授权已通过。实际演练将样例复制到仓库外的受控目录，每种规格可使用不同计划。冻结文件并保留其 SHA-256，禁止把令牌、凭据或密钥写入计划。

1. `entry` 是独立负载均衡的 HTTPS 根地址。使用受信任的证书，内部 CA 通过运行环境的 `SSL_CERT_FILE` 提供。`host_ids` 填写各应用宿主机的稳定标识摘要，如在各 Linux 宿主机运行 `sha256sum /etc/machine-id` 取得首列。另留设备清单、故障域与控制台证据，摘要不同本身不足以证明物理隔离。
2. 使用隔离测试库和可丢弃的合成租户。开启多租户，`tenant` 和 `quota_tenant` 均为正常租户，后者 `maxMembers=1` 且只有一个有效成员、一个内置 `user` 角色。`candidate_account` 是已同步到 System、尚未加入该满员租户的合成账号。冻结人工成员变更。先使用自有登录流程取得权限覆盖两个测试租户的临时平台管理员令牌，剩余有效期应覆盖整轮。仅从进程环境注入 `EAGLE_DRILL_TOKEN`，不要打印、传入命令行或提交。采样器全程复用该令牌。
3. `phases` 每秒按固定速率发送请求对。每对包含一次正常租户的角色读或写，以及一次满员租户的成员添加。后者必须为 HTTP 400 且业务码为 41011。正常租户每四次含一次创建，其他读取已知角色。`workers` 是压测端并发上限。基线、阶梯、突发、长稳和退出后阶段分别指定时长及每秒请求对数。退出后速率至少取长稳速率。示例仅用于联调，实际档位、长稳时长、资源限额及预期流量由容量目标决定，记录实际速率、请求数与压测端水位。
4. `databases` 每个 PostgreSQL 实例一行，Auth、System 共享时在同一行分别填池。每个 `per_host` 项按单个应用副本连接池上限填写，`max_replicas` 和 `rolling_extra` 填各应用最大同时在线副本数和额外可持有连接的滚动副本数。Pod 终止期间仍占连接也要计入。独立后台连接填 `background`，运维和其他使用者的预留填 `reserve`，不要重复计入已包含在应用池中的作业。
5. 按实例核算 `unallocated = max - reserve - background - Σ[per_host × (max_replicas + rolling_extra)]`。示例假设不重叠滚动、没有额外后台池，三服务为 100 − 20 − 80 = 0。任一后端额外 1 个副本就超出 20 个连接。两个后端若分别扩到 8 副本并各额外滚动 2 个，至少需要 420 个连接。分库分实例时分别核验，不能转借剩余连接。`single_host` 只表示仅剩一组时的应用池上限。容量结论还要用实际负载和等待曲线验证。

## 有停机授权后才执行实采

下例在独立驱动机执行一轮。环境变量 `PLAN`、`MANIFEST` 和 `OUT` 分别指向已复核的计划、候选清单和全新私有目录。不要使用示例入口。精简单体去掉 `--exit-host`，其余规格每次只传一个方向。工具会创建测试角色与文件，使用满员租户逐次验证配额拒绝，测试结束后由环境负责人按隔离库和专用桶的生命周期统一回收。

```sh
python3 -B deploy/verification/host_drill.py "$PLAN" --manifest "$MANIFEST" \
  --mode ha --exit-host A --collect "$OUT"
```

| 交互标记 | 值守人员操作 | 采样器行为 |
|---|---|---|
| `BEGIN <入口>` | 复核维护窗口、真实路由、流量上限、备份和控制台。启动同步时钟的外部采集，记录双机资源及负载均衡的后端命中 | 检查合成租户和满员状态，记录旧文件、确认角色及请求时间序列，执行四段负载并逐笔核对 |
| `EXIT A` | 确认另一台及外部依赖健康，输入标记后立即由获准的控制台执行预定的真实主机退出，保存操作回执 | 从标记开始单调计时，持续读取原角色，记录入口异常。未下线前的成功不算恢复 |
| `OFFLINE A` | 独立确认主机已退出并保存时间，保持该机离线。不要等业务恢复再输入 | 使用原令牌连续三次读回旧角色与原文件，再写入并读回新角色和新文件。恢复时间包含人工核实延迟。对账后仅靠剩余主机跑退出后负载 |
| `RESTORE A` | 核实剩余主机单独承载整个窗口并完成取证，输入后通过控制台恢复 A | 记录恢复操作起点。此时方可恢复故障主机 |
| `BACK A` | 确认注册、探针、摘挂流、告警恢复和队列收敛，两个后端均有流量 | 新增角色、复查全部角色、文件及成员。完成后另起一轮交换 A 和 B |

窗口内仅在入口瞬断时重试恢复探针的读取。签发新令牌、提交写入或异常响应不做盲重试。操作与预期不符、数据错乱、持续失联、权限异常或资源耗尽时立即中止。**脚本退出不会恢复主机**。即使没有出现 `RESTORE` 提示，值守人员也须按回退预案恢复下线主机、核实两机健康和数据一致性，保全失败证据。状态不明的写入按测试前缀及数据库记录逐笔核对后再决定是否重跑。不得在原目录追加或覆盖上轮。

## 每轮证据单

`events.jsonl` 逐行记录运行号、相对毫秒、操作、状态、耗时、确认的合成业务键和摘要。`start.utc_start_ms` 用于与控制台、入口及监控时间关联。仅采样完整且客户端检查通过时生成 `observations.json`，其中 `review=external_evidence_required`。失败时保留日志，最后一条可能是 `aborted` 或未完成的请求。输出不包含令牌、原始响应或连接信息，仍应作为受控测试数据保管。不要将输入计划、采样日志、凭据和内部地址一并提交。

复制下表填入现场验收单。每轮单列原始证据位置、摘要、执行人、复核人和结论。缺项维持待验。脚本无法独立确认物理主机、实际转发路径、资源余量和集群状态。

| 项目 | 各轮需补齐的现场证据 | 判定 |
|---|---|---|
| 环境与故障 | 规格、运行号、提交与镜像摘要、主机指纹、节点配额、数据库及存储位置、控制台操作、出口/入口与两台后端的时间线 | 两台是不同故障域。LB 健康检查和后端日志证实双机 → 单机 → 双机。三服务另查 Consul 中 `auth`、`system`、`gateway-server` 的 passing 地址和内部令牌入口 |
| 服务恢复 | 主机退出时刻、首次稳定业务读写时刻、原令牌与浏览器 Session、重新登录、授权与 WebSocket 重连、告警触发及恢复回执 | 核心读写恢复 ≤ 300 秒。与脚本保守计时互证。区分旧令牌和浏览器 Session，脚本只验证前者 |
| 正确性 | 以 `confirmed` 的 ID、角色编码和租户查库，核对精确集合及重复项，联查文件元数据和对象摘要，记录待办事件、投递积压和死信变化 | 已确认写入缺失为 0。查明入口失败但库中存在的记录。确认旧文件由退出主机写入且由剩余主机读回，另一租户不得读取。记录恢复后新增文件与写入 |
| 性能 | 入口原始时序、各阶段并发和实际请求速率、成功数、失败数、超时与限流、满员业务码和正常租户读写 P95/P99 | 普通读 ≤ 300/800 ms，写 ≤ 500/1500 ms，按最近秩计算。全窗口 5xx ≤ 0.1%，另列故障窗口和预期拒绝，不用低流量结果证明高峰能力 |
| 剩余容量 | 双机及单机阶段按实例留存 CPU、内存、GC、I/O、网络、数据库活动和等待连接、事务耗时、请求积压、目标及可持续吞吐 | 对比实测负载与目标峰值。余量按同一流量模型下满足延迟及错误目标的持续吞吐减目标峰值计算。未压到边界时只报告已证实下界。压测端发不出计划速率时不得签收 |
| 连接池和嵌套事务 | 每库 `SHOW max_connections`、预留与其他会话，逐实例核对 `hikaricp_connections_max`、`hikaricp_connections_active`、`hikaricp_connections_pending`。归档同版 `failureSmokeTest` 嵌套事务结果和现场并发曲线 | 记录外层持有与内层 `REQUIRES_NEW` 同时占用的峰值、等待、超时及内外层提交/回滚结果。按[告警规则](../../eagle-services/observability/prometheus/alerts.yml)核实持续等待，不能用池上限替代实测 |

P1-07 按两个多副本规格及两个退出方向逐轮复核。P1-13 另含精简单体的容量报告。关联[技术债清单](../../docs/architecture/Eagle-Cloud-技术债清单.md)前先查验外部证据。脚本和离线测试不自动改变状态。

## R05–R07 的单机隔离复验

[2026-12-21 高可用单体复验](../../docs/architecture/verification/2026-12-21-R06-R07.md) · [2026-12-20 本机结果、失败样本与曲线](../../docs/architecture/verification/2026-12-20-R05-R07.md)

仅在本机 Docker Desktop 执行。三个显式 Gradle 任务新建各自的网络、数据库、缓存、应用和合成账号。控制器只操作 Testcontainers 返回的本轮资源。运行前确认当前 Docker 引擎为 `desktop-linux`，未设置指向远端的 `DOCKER_HOST`，没有其他高负载作业。不要传入线上入口、凭据或故障命令。预留一个半小时以上，按顺序执行，避免其他构建与负载相互干扰。

```sh
set -eu
export DOCKER_CONTEXT=desktop-linux
out=$(mktemp -d)
./gradlew --offline --max-workers=2 :eagle-services:eagle-smoke-test:check :eagle-services:eagle-smoke-test:failureSmokeTest
for mode in lite ha services; do
  ./gradlew --offline --console=plain --max-workers=2 \
    -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z \
    ":eagle-services:eagle-smoke-test:${mode}CapacityProbe" >"$out/$mode.log" 2>&1
  python3 -B deploy/verification/capacity.py "$mode" "$out/$mode.log" \
    --curves "$out/$mode.csv" >"$out/$mode.json"
done
```

使用[计划样例](host-drill.example.json)的阶段时长、速率和并发预算。本地顺序为基线、阶梯、突发、暂停 A（`remainingA`）、暂停 B（`remainingB`）、长稳。精简单体跳过暂停。8 个工作线程中剩余不足 2 个空位或错过整个发送间隔时记录 `SATURATED`，不补发。`DRILL SLOW` 只记录时长达到 500 ms 的请求序号、操作、入口组、耗时和宿主负载读数，不记录请求内容。即使后续阶段通过，任何阶段失败都禁止整轮签收。只有清空暂存并完成对账后才继续采集后续阶段。

应用请求经本轮单体或 Gateway 端口进入，双副本按请求分流。每对请求包括一次独立满员租户的成员拒绝与一次正常租户角色操作，每四次操作含一次创建和三次读取。每段结束用 PostgreSQL 按租户、ID 和角色编码核对已确认角色，按 ID 和大小核对文件、恢复记录及残留。读写样本包含端到端响应和业务结果检查。任意非预期状态、超时、计划速率未达到或样本缺失均使验收失败。

- 长稳和单组阶段另设热租户。热租户占满本轮设定的两个 STOMP 席位，第三条连接被拒，正常租户保持连接。每次上传都用同一键再请求一次，断言返回原 ID。热租户的文件发布事务额外等待 180 ms。多副本规格还短暂停顿临时 MinIO，确认对象写入跨过停顿时间。精简单体使用本地卷，未注入块设备故障。
- 暂存表触发器使特定样本在首次发布时回滚。将 36 个热租户任务和一个正常租户任务同时调至到期，超过 32 条扫描页。另以热租户行锁在同一应用实例制造 18 个并发写入，记录预期的 429。使用直连 System 的 STOMP 和并发写入来验证实例额度，正常租户的计时请求始终走 Gateway 或单体。触发器和时钟调整仅用于一次性数据库。仅检查匿名聚合指标，禁止归档原始容器日志和密钥。
- 双副本在两个方向各暂停一组应用容器，驱动端显式选择剩余入口，使用原令牌核对读写及旧文件和跨租户拒绝。三服务另在一次性网络内启动[内部 Auth 入口](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/DrillAuthEntry.java)，只转发取公钥和机器令牌的请求。每个方向核对 Consul passing 实例数及存活组收到的 JWK 成功请求增量。暂停超过注销周期后，解冻并重启本轮退出的三个应用容器，等待注册恢复，刷新端口。恢复后两组重新读写。暂停耗时包含主动探测，未测独立负载均衡摘流、宿主机断电或现场告警。`physical_host_verified` 始终为 `false`。
- `capacity.py` 输出数值摘要和可选 CSV。实例序号按本阶段实际参与的实例排列，三服务每组三行依次对应 Auth、System、Gateway。CPU 为 JVM 进程占用比，内存为 JVM 内存池使用字节。数据库提交、回滚按数据库累计，包含预期业务拒绝和故障注入。嵌套事务的独立验证在 `failureSmokeTest` XML 的 `CAP TX`、`CAP TX_DONE` 标记中。每 15 秒采一组资源快照，短时尖峰可能落在采样点之间。

### 高可用单体的瞬时延迟诊断

`haCapacityProbe` 在正式计时前使用一次性 PostgreSQL 连接锁住满员租户。确认业务请求确实在等该连接，正常租户读取完成后再持有至少 600 ms，随后释放并核对 Tomcat 耗时。两个对照请求不计入计划。每对计时请求增加合成序号；Tomcat 仅记录序号、耗时和状态码。结束时按请求和入口检验完整集合。重复、缺失、入口或状态不符都拒绝签收。

独立控制连接约每 250 ms 查询一次 `pg_stat_activity`，记录调度延迟、往返时间及全库锁和 I/O 等待数。锁查询时长含执行时间。独立探针占用一个预留连接。只在对应 JVM 上匹配与请求相交、总时长至少 10 ms 的安全点。暂停另一组应用造成的日志跳变不属于存活组停顿。`capacity.py` 输出各段最慢样本，含普通请求和预期配额拒绝。单次 SQL 快照无法排除间隔内的短时锁等待。

macOS 另可在上述演练前启动换页采样。在当前终端使用同一个 `out`，在 HA 完成后结束本轮采样，再执行带 `--vm-stat` 的汇总。仅适用于每 21 行重复累计值、共 22 列的 `vm_stat 1`。其他系统省略该可选文件。

```sh
vm_stat 1 | perl -MTime::HiRes=time -ne '$|=1; if (/^\s*\d/) { printf "%.0f %s", time()*1000, $_; }' >"$out/ha.vm" &
monitor=$!
trap 'kill "$monitor" 2>/dev/null || true' EXIT
caffeinate -i ./gradlew --offline --console=plain --max-workers=2 \
  -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z \
  :eagle-services:eagle-smoke-test:check :eagle-services:eagle-smoke-test:haCapacityProbe >"$out/ha.log" 2>&1
kill "$monitor"
trap - EXIT
python3 -B deploy/verification/capacity.py ha "$out/ha.log" --vm-stat "$out/ha.vm" \
  --curves "$out/ha-sampled.csv" >"$out/ha-sampled.json"
```

`host_memory` 仅列客户端耗时 ≥ 500 ms 的计时请求。`swap_windows` 各行依次为相对请求开始的起止毫秒、换入页数、换出页数。窗口可延伸到请求之外，多笔请求可能命中同一秒，不能相加或归因到单个进程。
