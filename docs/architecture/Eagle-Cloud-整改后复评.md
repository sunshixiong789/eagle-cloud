# Eagle Cloud 整改后复评 · 17 个维度

2026-12-17 · 评审基线 `61da69f4` · [首轮报告](Eagle-Cloud-架构评审报告.md) · [历史台账](Eagle-Cloud-技术债清单.md) · [生产验收标准](Eagle-Cloud-生产验收标准.md) · [本轮实测数据](verification/2026-12-17-review.json)

**保留双模式架构，暂缓正式生产签收。** 本轮按[既有优先级](../adr/0001-platform-positioning.md#q58-按风险排优先级)提出 19 项复评意见，P0 共 4 项、P1 共 12 项、P2 共 3 项。其中 R05、R06 延续原 P1-07、P1-13。其余包含原任务的验收范围补充和新发现，不能直接加到旧清单的总数上。原 P3 九个方向[仍按条件启动](verification/2026-12-17-P3.md)。

最早应处理的是注销缓冲期仍能写业务数据和生产日志保留隐私原值。其次要确保不可解析的关键消息有可追踪的去处，并把同一候选的恢复、性能与部署证据落实到发布流程。这四项中，前两项已在隔离容器复现，后两项来自实现及已有测试。未将静态风险记为已发生事故。

## 本轮复查

| 场景 | 精简单体 | 高可用单体 | 三服务 |
|---|---|---|---|
| 已进入 CLOSING 后创建角色及上传文件 | 两次 201，均落库 | A 发起注销，B 两次 201，均落库 | 经 Gateway 两次 201，均落库 |
| 增删黑名单后包含合成邮箱原值的应用日志 | 未采样 | 4 行 | 4 行 |
| 删除已分配角色后请求角色详情，再导出成员 | 404，导出仍有原角色 ID | 同左 | 同左 |
| 重复提交同一上传，再同键更换内容 | 两个不同 ID，换内容仍 201 | 同左 | 同左 |
| 合法 2 MiB 文本上传，业务默认上限 50 MiB | 413 | 413 | 413 |
| 5 秒有效公告，缓存预热后越过到期时间再读未读数 | 未采样 | 1 → 1 | 1 → 1 |

采用本机 Docker Desktop、生产配置、JDK 25 和 Gradle 9.9.2，复用[现有冒烟环境](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L51)，在仓库外建立临时诊断用例。使用独立 PostgreSQL、Redis 和合成租户。高可用单体配 MinIO，三服务配 MinIO、Consul 和 RabbitMQ。高可用单体在发起注销后才启动第二副本进行复查，前序用例在首副本执行。三服务为一组，均未执行物理主机退出。实测 JSON 保存本地产物摘要及白名单观测值，不含原始日志、令牌和用户内容。

- `build jacocoTestCoverageVerification :eagle-services:eagle-smoke-test:check` 成功，188 个任务复用增量结果。另以 `./gradlew --offline --no-build-cache test --rerun jacocoTestCoverageVerification` 强制重跑，19 个模块共 1,537 项通过，零失败、错误及跳过。`./gradlew --offline -p build-logic test --rerun` 对应 16 项通过。
- 规则和事件清单、Compose 预检通过。验收脚本 30 项、发布脚本 7 项、Compose 测试 2 项通过。定向诊断记录实际行为，进程正常结束只说明采集成功。上表的反例还未成为常规回归用例。
- 未重建正式候选、运行完整发布套件、重跑整仓模板导出、运行外部 CI 或访问共享环境。旧版 [RC1](verification/2026-12-16-RC1.md)、[P1](verification/2026-12-17-P1.md)、[P2](verification/2026-12-17-P2.md) 仅作为原范围的历史证据。没有依据推断生产发生过数据泄露或业务损失。

## 17 维核对

按该维度关联的最高风险排序。每行给出可保留的能力、仍需补齐的证据和下文对应的整改项，跨维度问题仅计一次。

| 维度 | 已有依据 | 仍需整改或验收 |
|---|---|---|
| 10 认证、授权与多租户 | 已有撤权时限、切租和角色范围回归 | 目标租户状态、账号存在性与跨租户管理写入 [R01](#r01) [R08](#r08) |
| 04 轻量 DDD 与领域建模 | Tenant 具备冻结、续期和关闭规则，成员有 Owner 保护 | 聚合规则要覆盖所有写用例，角色删除需处理引用 [R01](#r01) [R09](#r09) |
| 07 模块间通信与业务编排 | 已有账号终态锁与成员角色协作端口 | 普通业务写与注销并发、注册事件迟到、分配和删除竞态 [R01](#r01) [R08](#r08) [R09](#r09) |
| 11 通用业务模块 | 邀请、文件暂存、文件范围及分页清单已经接入 | 冻结写入、文件重试、状态收敛与公告到期 [R01](#r01) [R10](#r10) [R12](#r12) [R17](#r17) |
| 13 日志、监控与可观测性 | 已有日志与链路联查、实例失联及延迟告警演练 | 输出源脱敏、重试耗尽告警和关键审计归因 [R02](#r02) [R12](#r12) [R13](#r13) |
| 08 事件驱动与异步任务 | 已处理无匹配路由、可解析但缺字段事件及人工重放 | 无法反序列化时的隔离、退避和重启恢复 [R03](#r03) |
| 15 部署与持续集成 | 四镜像按摘要验收，发布前执行模板校验 | 版本推广前缺同候选恢复与性能校验，部署侧未贯穿摘要 [R04](#r04) |
| 17 架构收敛与实施路线图 | 13 份 ADR、A01–A15 与分批验收已有对应关系 | 将复评反例和双机报告绑定到同一版发布决策 [R04](#r04) [R05](#r05) [R06](#r06) |
| 01 底座定位与设计原则 | 统一 SaaS，安装时选单体或三服务，沿用相同业务目标 | 不能由同机进程退出推导整机恢复，也不能承诺未实测容量 [R05](#r05) [R06](#r06) |
| 12 缓存与基础设施 | 已修共享字典、游标精度、回滚污染和迟到覆盖 | 慢对象存储、拒写后可读旧游标、缓存中的过期公告 [R11](#r11) [R14](#r14) [R17](#r17) |
| 06 数据访问与事务管理 | 成员并发与短事务暂存已验证 | 跨事务角色引用、下载等待连接、嵌套事务峰值 [R06](#r06) [R09](#r09) [R11](#r11) |
| 03 模块划分与架构边界 | [Modulith](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/ModulithArchitectureTest.java#L56) 验证九模块依赖方向，未发现必须拆分的依据 | 由角色所有者与成员所有者共同维护引用，避免穿透仓储 [R09](#r09) |
| 05 六边形架构与依赖装配 | 端口隔离存储和租户协作，单体复用实现 | 调用存储的事务边界及生成服务的可选依赖 [R11](#r11) [R15](#r15) |
| 09 API 设计与异常处理 | 新旧分页并行，[StablePage](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/dto/StablePage.java#L18) 校验排序与偏移 | 上传幂等、终态、实际限额和错误契约 [R10](#r10) [R12](#r12) [R16](#r16) |
| 16 AI 辅助开发与代码生成 | 规则检查、模块生成和模板工作流已接入 | 新建最小服务不能由全特性模板代验，需补生产行为用例 [R15](#r15) |
| 14 测试与架构约束 | 默认测试与架构检查通过，已生成分级报告 | 把本轮反例变成失败用例，防止关键分支继续下降 [R18](#r18) |
| 02 技术栈与工程化 | 当前离线构建及两种模式可运行，BOM 管理版本 | 适配器与 Spring Data 版本差异、生成物升级兼容性 [R19](#r19) |

## P0 · 建议阻断正式发布

以下保留复评时的反例。整改实现和补验范围见 [R01–R04 复验记录](verification/2026-12-17-reassessment-P0.md)，R05、R06 的跨主机证据单列。

### R01

**注销冻结未覆盖目标租户的业务写入** · 实测 · tenant、userrole、file · A04/A05 · 复开 P2-01 的冻结验收

[注销缓冲期](../adr/0007-multi-tenancy.md#q26-补齐退出与恢复流程)要求冻结写入。以合成平台管理员创建租户，发起 `REQUEST_CLOSURE`，确认状态为 `CLOSING`，再在该目标租户创建普通角色、上传小文件。三种规格均返回两次 201。每轮在该租户新增 1 个角色和 1 个已发布文件，末次查询仍为 `CLOSING`。未测试普通用户绕过认证，也未据此推断已关闭租户的全部行为。

[成员角色分配](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipCommandImpl.java#L85)会锁租户并检查可用性。[角色创建](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L42)和[上传预留](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L71)没有相同约束。建议由 tenant 暴露受控写入检查，将检查与本地写入置于互斥的事务边界，对外部存储阶段另做发布前复核，逐项列明允许的续期、撤销和导出操作。

**关闭条件**　在两种模式交错执行冻结、创建角色、上传、后台重放。冻结提交后禁止新增或发布普通业务记录，无误发事件，待处理文件有明确去向。独立验证暂停、到期、关闭与撤销，合法租户及受控管理操作不受影响。

### R02

**正常管理操作将敏感原值写入应用日志** · 实测与静态 · Auth、日志治理 · A13 · 补验 P0-14

使用唯一合成邮箱新增再移除邮箱黑名单，分别返回 201、204。高可用单体首副本和三服务 Auth 的原始日志中各有 4 行同时包含黑名单标识和完整测试邮箱。[应用服务](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/service/BlacklistApplicationService.java#L62)和[提交后缓存同步](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/BlacklistCacheSyncHandler.java#L47)均记录原值。[缓存异常](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/cache/RedisBlacklistCacheStore.java#L31)和[消息反序列化失败](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/listener/AbstractAmqpListener.java#L129)也有原值或完整报文输出路径，后两项为静态检查。

**关闭条件**　源端仅记录必要标识和脱敏字段。用合成邮箱、手机号和敏感报文标记覆盖增删、Redis 失败、不可解析消息。检查所有副本的原始日志、异常链、采集结果与告警内容，无原值、令牌或完整报文。仍可按记录 ID 和请求标识定位失败。

### R03

**不可解析的死信在应用侧立即回队** · 源码及已执行单测 · AMQP、事件消费方 · A09 · 扩展 P0-08

[分发器](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/AmqpMessageDispatcher.java#L89)在反序列化失败时先执行失败回调，主队列拒绝入死信，死信分支抛 `ImmediateRequeueAmqpException`。[死信容器](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/config/EagleAmqpAutoConfiguration.java#L157)清除通用重试策略。[现有测试](../../eagle-starter/eagle-amqp-starter/src/test/java/com/eagle/amqp/support/AmqpMessageDispatcherTest.java#L129)正是断言立即回队。此前验证的缺业务字段事件能够解析，损坏的报文到不了该业务处理分支。实际重投次数还取决于 Broker 策略，未实测线上队列空转或丢失。

**关闭条件**　按 [E1 规则](../adr/0006-event-reliability.md#L15)为不可解析报文提供受控隔离、去重和最少元数据。隔离存储失败时有界退避并告警。以损坏报文后接合法消息，覆盖重启、隔离失败、修复及重复重放，证明可追溯、合法消息继续消费、业务只生效一次。单体分别覆盖持久化载荷解析失败。

### R04

**版本推广和实际部署未强制核对同一候选的全部证据** · 流程核查 · 构建、发布与部署 · A01/A14/A15

[发布工作流](../../.github/workflows/release.yml#L130)在标签推送时调用 `--promote`。[候选脚本](../../deploy/release/candidate.py#L182)有四组冒烟、镜像 ID 和工作区校验，推广前没有强制验证 [ADR-0012](../adr/0012-deployment-release.md#L21) 要求的性能及关键恢复结果。[三服务退出分支](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L325)依赖 [单独的可靠性开关](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/TenantSmokeEnvironment.java#L112)。[独立演练](../../deploy/verification/reliability.py#L22)存在，发布脚本未要求其报告绑定本次摘要。这里观察到的是标签推广条件，生产仍有[另行签收要求](../../deploy/release/README.md#L24)。

[Helm 模板](../../deploy/helm/eagle-service/templates/deployment.yaml#L26)使用仓库和标签，[Compose 校验](../../deploy/compose/verify.py#L48)校验摘要格式但不对照批准清单。旧报告可通过人工流程排除，仓内缺少贯穿两条部署路径的自动检查。

**关闭条件**　区分候选暂存、版本推广和生产准入。把提交、四个镜像摘要、迁移、回退目标、规格、性能及恢复证据绑定为可复核的一次验收。缺报告、过期报告、不同批次混装或仅标签部署均被拦截。用批准清单渲染并核对实际运行摘要。复验中途推广失败时继续采用旧完整清单。

## P1 · 必须在版本生产签收前处理

后续进度见[R06、R07 高可用单体两轮复验](verification/2026-12-21-R06-R07.md)、[R05–R07 本机暂停、容量与租户混合长稳复验](verification/2026-12-20-R05-R07.md)和[复评 P1 整改、验收范围和待验项](verification/2026-12-17-reassessment-P1.md)。以下保留复评时的证据和关闭条件。

### R05

**真实应用主机退出仍待验** · 原 P1-07 · 运维、两种部署负责人 · A05/A08/A12/A14

[已有本机结果](verification/2026-12-17-P1.md)与这次换副本复查只能证明同机行为。没有可停机的独占双机。未证实主机失联后负载均衡摘流、服务发现更新、旧会话和文件在另一台仍可用。

**关闭条件**　按[双机手册](../../deploy/verification/host-drill.md)在高可用单体和三服务各演练 A、B 两个方向。使用独立入口、控制台和持久层。保存主机、流量、授权、WebSocket、文件、事件与告警证据。核心业务稳定恢复 ≤ 300 秒，所有已确认核心写入逐笔核对，缺失为 0。恢复后两机重新承接业务。

### R06

**单机余量和弹性扩容连接预算未证实** · 原 P1-13 · 数据库、运维 · A11/A14

[示例计划](../../deploy/verification/host-drill.example.json)按两台应用机、Auth 和 System 各 20 个连接、共享数据库上限 100、预留 20 估算，整套 80，额外余量为 0。[Helm 默认 HPA](../../deploy/helm/eagle-service/values.yaml#L51)上限 8。若两个服务均使用该值和默认池，8 × 20 × 2 = 320，尚未计滚动更新。只在共享同一数据库实例且未调整默认值时适用。既有 16 个并发占用连接的嵌套事务实验不能证明该上限安全。

**关闭条件**　按每个数据库的实际池、HPA 上限、滚动并发、后台与运维预留分别核算。三规格均执行基线、阶梯、突发、长稳和租户混合负载。多副本再按 R05 单机承载目标流量，保存实际吞吐、P95/P99、5xx、CPU、内存、池等待及嵌套事务提交回滚曲线。普通读 ≤ 300/800 ms，写 ≤ 500/1500 ms，5xx ≤ 0.1%。没有压到瓶颈时仅报告可证明的余量下界。

### R07

**租户公平性只验证了成员配额的一种负载** · 验收缺口 · tenant、资源所有域 · A11 · 扩展 P1-04

[统一配额目标](../adr/0007-multi-tenancy.md#L19)还包括 API、存储总量、单文件、异步并发、批处理与 WebSocket。[P1 负载](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ReliabilityProbe.java#L47)和[双机采样器](../../deploy/verification/host_drill.py)以满员租户被拒与正常租户角色读写为主。快速拒绝的业务请求很少持续占用共享资源。网关已有限流，仍缺单体和三服务针对实际资源耗尽的等价证据。

**关闭条件**　按已交付资源列清单，标记额度来源、分配单位、原子计量、释放或补偿、拒绝码和告警。分别施加持续文件写入、慢存储、异步积压、长连接和 API 突发，叠加重试，正常租户达到 R06 门槛。未启用的业务能力保留条件启动。

### R08

**只有未注销记录，不能证明账号真实存在** · 静态 · userrole、tenant · A02/A03

[生命周期写锁](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/persistence/JdbcAccountLifecycleAdapter.java#L18)在缺行时插入 `deleted=false`，[校验适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantAccountLifecycleAdapter.java#L16)只对已删除状态拒绝。[初始 Owner](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantApplicationService.java#L89)和[添加成员](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L58)随后可以创建活跃资格。注册事件延迟与从未存在的账号目前难以区分，错误账号可能占名额并被计入有效 Owner。原 P0-01 对注销终态的保护仍有价值。

**关闭条件**　明确未同步、有效和已注销三种事实。无效 ID 拒绝，未知账号不得直接构成有效 Owner。若需容忍延迟，保留可收敛的待确认状态。覆盖正数但不存在、注册延迟、删除先到、重复事件和并发加人，核对名额、Owner 和角色无残留。不得在持锁事务中同步调用 Auth。

### R09

**删除角色后，成员仍携带已删除角色的 ID** · 三规格实测 · userrole、tenant · A02/A04

正常创建业务角色并分配给成员，删除返回 204，角色详情返回 404，成员导出仍包含原 ID。[删除入口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L69)和[成员角色集合](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/TenantMember.java#L77)之间缺少引用收敛。[校验适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantRoleValidationAdapter.java#L49)的分配前校验也不能排除并发删除。此次证据证明引用残留，未证明已删除角色仍可授权。

**关闭条件**　优先采取被引用时明确拒绝删除，或通过受控写契约在同一事务清理关联。覆盖先删后加、先加后删、并发两种锁序及失败回滚。校验成员详情、导出、回填再提交、权限和审计一致，保留无物理外键及模块边界。

### R10

**同一上传请求重试会创建新文件** · 三规格实测 · file、API · A07/A08

用连续提交模拟响应丢失后的重试，不注入网络故障。保持同一租户、操作者、文件名、字节及 `Idempotency-Key` 连续上传两次，均返回 201，ID 不同，数据库有两条已发布记录。保持同一键更换内容仍返回 201。[入口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/interfaces/controller/FileController.java#L63)没有约定该键，[每次上传](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L72)生成新的对象路径。[发布事务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java#L44)处理同一文件 ID 的并发发布，不覆盖客户端重投。这里检验的是 [Q25 目标](../adr/0009-api-evolution.md#q25-按风险选择幂等策略)，现有客户端尚无可依赖的幂等约定。

**关闭条件**　明确重试窗口、业务键、内容指纹和查询路径，保留旧客户端兼容策略。多实例同键同内容并发及丢失响应后返回同一业务结果，同键异内容冲突，跨租户互不命中。对账元数据、暂存、对象及计量，只产生一份业务副作用。

### R11

**慢对象存储会延长数据库事务** · 静态 · file、数据访问 · A08/A11

[下载服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L117)在只读事务内先查元数据和范围，再调用 [MinIO 打开对象流](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/MinioFileStorage.java#L41)。[客户端装配](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java#L19)未见该路径的明确时限。等待存储首包可能延长连接占用，后续向客户端传完文件的整段时间不能由此推定。

**关闭条件**　短事务内取得已授权的不可变对象定位信息，事务外限时打开流，明确并发删除语义。阻塞存储 Fake 断言调用时无数据库事务，再实测慢首包、读取中断、资源释放和另一租户延迟。

### R12

**上传恢复耗尽后，客户端仍持续收到等待提示** · 静态 · file、运营 · A08/A12

[恢复任务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/domain/repository/PendingFileUploadRepository.java#L32)不再扫描达到 [8 次上限](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/domain/model/PendingFileUpload.java#L33)的记录。[状态查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L135)据删除标志判断待处理，[控制器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/interfaces/controller/FileController.java#L106)仍可能返回 202 和 `Retry-After: 300`。已有[耗尽视图与人工处理](../../deploy/operations/README.md)，客户端与告警仍缺少清晰的终止信号。

**关闭条件**　连续失败至最后一次租约结束，区分待重试、人工处理和成功，记录最老待处理年龄和告警恢复。重复同一工单仅重放一次，验证文件可下载、已删除文件不复活、关闭租户不得误发布。

### R13

**关键变更有记录，但部分操作无法还原责任人和差异** · 静态与历史限制 · 审计、tenant、userrole · A13

[关键变更触发器](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612170001__operational_evidence.sql#L17)与业务同事务，但 DELETE 分支没有设置操作者，成员角色关联行只有成员和角色标识。关键表没有完整的请求关联、前后状态和操作意图。[历史 P1-14](verification/2026-12-17-P1.md#L58)已说明数据库登录主体的限制。取消注销和完成注销仅看 UPDATE 难以区分，不能仅由此推断其他日志也无记录。

**关闭条件**　依据 [Q30](../adr/0007-multi-tenancy.md#q30-审计按后果分级)，在同事务或可靠事件中关联操作者、目标租户、动作、必要差异及请求标识。以两个操作者先后完成授权、移除、撤销及关闭，逐笔还原并验证失败回滚、查询权限和归档后可查。拒绝复制原始请求或凭据。

### R14

**已读游标提交后缓存更新失败，旧值可能长时间有效** · 静态 · announcement、Redis · A06/A07

[写游标](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L121)已做到提交后推进和防倒退，但脚本失败只记警告。[查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L102)命中旧值就返回。只拒写、仍能读取的 Redis 可使旧游标保留至原 TTL，最长接近 30 天，期间再次成功推进可提前修复。这里与已修复的微秒精度、回滚及迟到回填不同。

**关闭条件**　预热旧游标，令 Redis 只拒写，提交新游标后恢复 Redis，在另一副本查询列表和计数。用有界修复、版本校验或短时回源保证在约定窗口收敛，验证失败可观测、并发旧读不回退、修复不引发无界回源。

### R15

**最小生成服务未继承现有服务的生产撤权保障** · 静态 · build-logic、resource-server · A05/A15

[默认特性为空](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ScaffoldServiceTask.java#L118)，[生成器](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L148)加入资源服务器，Redis 依特性引入。[撤权装配](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/TokenBlacklistAutoConfiguration.java#L25)依赖 Redis 类路径，[解码器](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/BlacklistCheckingJwtDecoder.java#L43)缺少校验 Bean 时返回已解码 JWT，Redis 异常[默认允许放行](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/properties/ResourceServerProperties.java#L54)。System 和单体的 prod 配置已显式关闭异常放行。此项仅针对将新生成的受保护服务接入统一 SaaS。

**关闭条件**　最小特性与含 Redis 的样例都执行 prod 行为测试，而不只跑[完整特性样例](../../build-logic/scaffold/src/main/groovy/eagle.scaffold-conventions.gradle#L50)。要求撤权的服务缺少校验能力时启动失败或明确拒绝，覆盖撤权后旧令牌、Redis 异常、摘流与恢复。同步生成模板、规则、AI 使用说明及整仓导出验证。

### R16

**实际上传限额与业务配置不一致** · 三规格实测 · 入口、file、API · A08/A15

[单体](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml#L267)和 [System](../../eagle-services/eagle-system-service/src/main/resources/application.yml#L253)的业务默认值为 50 MiB。合法小文本成功，同一入口提交 2 MiB 文本三次均得到 413，响应未读到预期的数值业务码。核对本机 Spring Boot 4.2.0 `MultipartProperties` 源码，未覆盖时单文件和整请求分别为 1、10 MiB。仓内未找到两层上限的一致配置，外部代理也可能更严格。不能仅从 413 判定具体哪一跳首先拒绝。

**关闭条件**　统一代理、Gateway、Servlet、业务和存储边界，计入表单开销。根据内存与暂存容量决定明确上限，避免直接放大当前[整文件读入内存](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L81)的并发成本。测试临界值前后、合法 2 MiB、超限响应结构及请求标识，拒绝时无残留。

## P2 · 迭代消除

[R17–R19 已完成整改和本机验收](verification/2026-12-17-reassessment-P2.md)。下文保留当时的实测结果和关闭条件。

### R17

**已过期公告仍计入未读** · 高可用单体及三服务实测 · announcement · A06

[数据库查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/repository/AnnouncementRepository.java#L23)约束到期时间，[活跃列表缓存](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L57)保留 60 秒，[命中后](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L81)仅按受众筛选。插入一条约 5 秒后到期的合成公告，预热得到 1，数据库确认到期后立即读仍为 1。未测完整陈旧时长。

**关闭条件**　在命中后按统一时钟过滤，或把过期时间限制到最近到期点。验证到期前、边界和到期后列表、计数及已读游标一致，覆盖两个租户、全部受众及缓存回源。

### R18

**构建通过仍有关键分支缺口** · 本轮重算 · 质量、各模块负责人 · A01–A15

[分级脚本](../../deploy/verification/coverage_tiers.py#L39)按包报告差异。27 个包低于建议值，安全关键分支 66.80% 对目标 85%，应用服务 66.10% 对 75%。[构建门槛](../../build-logic/src/main/groovy/eagle.java-conventions.gradle#L127)和分级报告口径不同。P2-08 的差异报告已经交付，覆盖目标尚未全部达成。

**关闭条件**　先把 R01、R02、R09、R10、R16、R17 的实测反例固化，再补失败与并发分支。以本轮输出为基线，对新增关键代码验证差异不倒退，保留历史差距和排除项审查。执行 `python3 -B deploy/verification/coverage_tiers.py` 查看逐包缺口。覆盖率不替代行为断言。

### R19

**Redis 适配层有明确的升级兼容边界** · 制品核对 · BOM、Redis Starter · A06/A07/A15

本地单体包同时含 `redisson-spring-data-41-4.8.0.jar` 和 `spring-data-redis-4.2.0.jar`，与 [BOM 说明](../../eagle-bom/build.gradle#L26)一致。仓内未见新增 `jsonCommands()` 的实际调用，本轮常用链路可以运行。此项是升级前验证要求，未发现由这组版本导致的现网故障。

**关闭条件**　在依赖变更和使用新增 API 前，对齐实际适配能力，验证新旧版本滚动期间的缓存键与序列化、Redis Session、脚本、撤销、字典和公告游标。对不可用能力建立明确限制与回退测试。

## 复验顺序

1. **先保护业务状态和日志。** 由 tenant、Auth、System 和 AMQP 负责人将 R01–R03 变成可重复的失败用例。修复后再跑原 P0-02、P0-07、P0-08、P0-14 和 P2-01 的对应场景。
2. **并行补发布门禁。** R04 先用缺项、混合摘要和旧报告做反例。保留通过摘要和本次验收记录的一一对应关系，代码或配置改变后重验受影响项。
3. **在容量验收前解决会改变资源模型的缺陷。** 先处理 R07–R16，尤其是文件、配额和数据库事务。再冻结版本，完成 R05、R06。外部环境未到位时保留待验。
4. **持续治理。** R17–R19 纳入相应领域迭代。任何一项成为客户承诺或本次上线前提，按 ADR-0001 Q58 提前。保留模块化单体与三服务共用核心业务契约，暂不以拆服务、Native 或专属库替代以上整改。
