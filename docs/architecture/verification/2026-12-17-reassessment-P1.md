# 2026-12-17 · 复评 P1 整改与验收

[复评原文及关闭条件](../Eagle-Cloud-整改后复评.md#r05) · [上一批 R01–R04](2026-12-17-reassessment-P0.md) · [生产验收标准](../Eagle-Cloud-生产验收标准.md)

本轮从 `a9f07c9b` 开始。精简单体、高可用单体与三服务分别验收。只用本机隔离资源，未操作共享环境、外部入口或真实主机。以下结果不构成候选推广或生产批准。

**本机结果**　复评 P1 共 12 项。R08–R16 共 9 项在下列本机范围内已实现并验证。R05、R06、R07 共 3 项仍有未完成的验收条件。R05、R06 分别沿用原 P1-07、P1-13，不重复计数。R15 的真实发现链路和 R16 的外部入口依据实际安装另行签收。

**后续记录**　[2026-12-21 高可用单体复验](2026-12-21-R06-R07.md)及[2026-12-20 R05–R07 本机复验](2026-12-20-R05-R07.md)保留早期失败和现场待验条件。

## 提交索引

- `8864f7e3` 覆盖连接预算、Helm 与演练计划。
- `feb63c31` 覆盖最小服务模板、生产撤权和就绪探针。
- `778a77bc` 覆盖公告游标和发布证据的 TTL 校验。
- `27d35c66` 覆盖租户资源、成员与角色、审计、文件及跨规格联调测试。

## R05–R07 · 容量和租户公平性

- **R05 已实现但待验证。** 缺少两台独占且允许停机的应用机。按[主机演练手册](../../../deploy/verification/host-drill.md)在高可用单体和三服务分别完成 A、B 两个退出方向。保存独立入口摘流、会话、权限、WebSocket、文件、事件、告警和双机恢复记录。逐笔核对已确认写入，要求缺失为 0，稳定恢复不超过 300 秒。
- **R06 已实现但待验证。** [计划检查](../../../deploy/verification/host_drill.py)按每个数据库累加各服务的单副本池上限 ×（最大副本数 + 滚动额外数），再加独立后台池和运维预留。示例库 100 个连接，预留 20，Auth 与 System 各 2 × 20，未分配为 0。[Helm](../../../deploy/helm/README.md)按服务拦截超额，三份配置 lint 和渲染通过。两后端分别改成 8 副本或额外 1 个滚动副本均被拒。还需核对现场池、终止中 Pod 和生产负载。缺三规格基线、阶梯、突发、长稳及多副本剩余单机的吞吐、P95/P99、5xx、资源用量、池等待与事务曲线。
- **R07 已实现但待验证。** [资源清单](P1-inventory.md#r07-租户资源)记录各额度来源、计量及释放。离线测试覆盖单租户异步积压超过一页时其他租户仍入选，连接重复断开不重复释放，三个导出端点共享预算。文件写入、重试和热点租户与正常租户混合的容器采样见下表。慢存储、恢复队列积压分别注入，尚无生产目标流量下五类压力叠加的长稳结果。

## R08–R09 · 成员与角色

- **R08**　[账号校验](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantAccountLifecycleAdapter.java)在账号生命周期锁内检查本地档案和注销终态。未同步、非法、未知和已注销均拒绝，注册事件尚未到达时由调用方稍后重试。新建租户指定 Owner、直接加人、提权和默认成员协同经过相同边界。无持锁远程请求。验证正数未知 ID、注销抢先、重复投递、并发配额和唯一 Owner。存量异常按[只读核查步骤](../../../deploy/operations/README.md)人工确认，不自动删除。
- **R09**　[角色删除](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java)在租户共享锁内检查成员引用，分配在排他锁内验证角色。真实 PostgreSQL 控制两种先后顺序，分配先成功则删除返回 409，解除引用后删除返回 204，迟到的分配返回 400。检查成员列表、角色回填再提交、角色 404、导出无旧 ID、授权审计以及其他租户的权限隔离。未新增物理外键。

## R10–R12、R16 · 文件

[对外契约](../../../eagle-services/docs/oss-minio.md) · [短事务及配额](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java) · [事务和恢复测试](../../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/file/infrastructure/storage/FileUploadRecoveryTest.java)

- **R10**　可选 `Idempotency-Key` 由租户、操作者和键摘要定位，沿用元数据保留期。同键同文件重试获取原 ID，异内容或删除后复用返回 409。无键保留旧行为。并发调用和重复提交后核对 ID、各副本下载的原始内容、跨租户隔离、暂存清零和两租户合计 62 字节的已发布记录。
- **R11**　只读事务取授权快照，事务外打开流，已授权的在途下载可完成。测试确认外层事务被挂起、流关闭、后续越权访问拒绝。使用 [MinIO 探针](../../../deploy/verification/storage_probe.py)加载本轮 System 可执行包，回环服务故意延迟首包 15 秒。实测慢请求 5042 ms 超时，另一读取 7 ms，截断读取失败，后续读取成功。这是客户端隔离实验，未测生产对象存储或外部代理。
- **R12**　自动重试 8 次后还要等最后 5 分钟租约结束，才从 202 转为 409 / 40010。扫描记录最老耗尽年龄，首次耗尽和清空各发一次通知。验证冻结暂停、发布回滚、并发认领、删除后不复活。H2 验证告警和恢复，PostgreSQL 验证工单权限、租户校验及重复操作只受理一次。[三服务测试](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java)用临时约束阻断发布，将扫描间隔改为 2 秒，依次提前下一次认领到期时间。实际经历 8 次调度、MinIO 写入和发布回滚，验证最终租约到期前为 202，到期后为 409 且无 `Retry-After`，记录耗尽告警。解除约束后重复同一工单返回 true、false，随后网关查询成功，下载与原文一致，暂存行清零。未等待实际 40 分钟。
- **R16**　单体、System 和 Gateway 默认单文件 8 MiB，整请求上限 52 MiB，默认每租户逻辑额度 1 GiB。边界用例单独设置 18 MiB 额度，提交 2 MiB、8 MiB 减 1 字节及 8 MiB，再提交 8 MiB 加 1 字节和超剩余额度的 2 字节。要求 413 携带数值码 40003 与请求标识，额度不足返回 409 / 40011，数据库仅 3 行、18 MiB 减 1 字节。外部代理和临时卷容量按安装环境复核。

## R13–R15 · 审计、缓存与生成服务

- **R13**　[事务监听器](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/base/infrastructure/audit/ChangeAuditContext.java)绑定 PostgreSQL 事务内的操作者及请求标识，触发器保留目标、动作和白名单差异。真实授权请求按标识查库。[恢复演练](../../../deploy/verification/recovery.py)使用 101、102 两个模拟参与人，在数据库里执行授权、撤权、申请注销、撤销、完成和回滚，核对权限、归档后的责任链和恢复结果。旧数据缺失的操作者不可追溯。
- **R14**　读游标改用 v3，提交后单调推进，10 秒 TTL，回源最多 4 个并发，耗时超过 1 秒的读取不回填。隔离 Redis 预热后临时拒绝 SET，确认数据库提交、更新失败日志和权限恢复。读取方在 13 秒断言窗口内同时核对列表和未读数；多副本从另一实例读取。另测回滚和迟到读。
- **R15**　最小和完整模板均携带 Redis，prod 强制撤权失败拒绝。使用真实解码器包装和模拟 Redis，核对缺 Bean、旧令牌、异常及恢复。Consul 检查 readiness 路径，Boot 的 Redis 健康指示器在连接桩上经历 UP、DOWN、UP。既有生成项目需要同步依赖和配置。实际服务发现摘流和重新加入需在目标集群确认。

## 验收批次

### 资源压力样本

[多租户容器测试](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java)将已认证 WebSocket 上限设为每租户每实例 2，固定同一后端，第三个同租户会话收到 ERROR，另一租户可连接。保持连接时，文件热点租户双路各写 16 个 256 KiB 文件，每个立即用原键再传一次并比对 ID。另一租户执行 60 次角色读取、20 次 1 KiB 文件上传。下表单位为毫秒，按向上取整的样本序号计算，20 个写样本的 P99 即最大值。

| 规格 | 读 P95 / P99 | 写 P95 / P99 | 正常租户失败数 |
|---|---|---|---|
| 精简单体 | 57 / 167 | 129 / 147 | 0 |
| 高可用单体 | 73 / 90 | 169 / 177 | 0 |
| 三服务 | 67 / 159 | 148 / 168 | 0 |

单独的突发阶段持有一个租户的行锁，确认其 12 个并发角色写入都在等待。该租户连续 3 次重试返回 429 并附 `Retry-After`，另一租户仍可读写。释放后 12 个请求全部提交，热点租户恢复访问。

并行构建期间，精简单体曾测得读 404 / 1033，三服务读 1288 / 3524，均超过门槛，断言中止，未取得该轮写分位数。另有一次三服务测试启动与重新编译共享了测试类目录，找不到 `SmsWebhook.class`。后续将构建与这两组测试错开，保留原门槛和超时。高可用单体为独立测试任务，当时整仓导出在另一目录执行。短样本不足以推定长稳吞吐或生产余量。

### 工程与运维

- 四组容器测试最终结果共 38 项通过，失败和跳过均为 0。精简单体 4 项、高可用单体 4 项、三服务 27 项、依赖故障 3 项。按每个任务最后一次的 JUnit XML 统计。高可用单体成功结果来自扩展后的单体批次，另三组取后续独立复跑。未开启依赖上一版本镜像的候选回退演练。
- 全仓 1551 个默认测试、16 个构建逻辑测试通过，含 NullAway 编译、Checkstyle、ArchUnit、Modulith 及 JaCoCo 门禁。最小、完整服务模板和模块模板通过。独立临时索引覆盖新增文件，导出改名后 1571 个文件通过残留检查，导出工程构建和覆盖率通过。
- 验证脚本 30 项、发布脚本 15 项、Compose 2 项通过，另完成 Compose 配置、清单和规则一致性检查，以及 Helm 3.18.6 三服务渲染与 4 项超预算拒绝测试。
- 隔离 PostgreSQL 备份恢复核对 Auth、System 数据、两租户文件摘要及快照后排除的 2 项变更。本次脚本记录的快照到模拟故障间隔为 3.244 秒，恢复耗时 17.627 秒，适用范围仅为该组样本。未据此推断应用主机 RTO 或生产 RPO。

### 复验命令

先完成构建，再串行启动容器任务。下列命令使用本地 Docker 上下文及已有离线缓存，MinIO 采用本机已有的相同发行版本镜像。

```bash
export DOCKER_CONTEXT=desktop-linux
./gradlew --offline -p build-logic test
./gradlew --offline verifyServiceTemplate
./gradlew --offline verifyProjectTemplate
./gradlew --offline build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check
python3 -B deploy/verification/storage_probe.py
python3 -B deploy/verification/recovery.py
python3 -B deploy/verification/catalog.py
python3 -B deploy/verification/rules.py
python3 -B -m unittest discover -s deploy/verification
python3 -B -m unittest discover -s deploy/release
python3 -B deploy/compose/verify.py
python3 -B deploy/compose/test_verify.py
./gradlew --offline --max-workers=2 -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z \
  :eagle-services:eagle-smoke-test:monolithSmokeTest \
  :eagle-services:eagle-smoke-test:monolithHaSmokeTest \
  :eagle-services:eagle-smoke-test:smokeTest \
  :eagle-services:eagle-smoke-test:failureSmokeTest
```
