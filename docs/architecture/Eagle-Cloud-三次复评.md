# Eagle Cloud 第三次复评 · 17 个维度与验收清单

2026-12-21 · 评审基线 `0d6133d5dcfbc702c138b211d24e3af2129f3c13` · [实测记录](verification/2026-12-21-T-review.json) · [生产验收标准](Eagle-Cloud-生产验收标准.md)

**第三次复评进度**　[T01–T03 三项 P0](verification/2026-12-21-T01-T03.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T01-T03.json)。[T04–T13 十项 P1](verification/2026-12-21-T04-T13.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T04-T13.json)。[T14–T19 六项 P2](verification/2026-12-22-T14-T19.md) 均通过本机验收，详见[实测记录](verification/2026-12-22-T14-T19.json)。R05、R06 物理双机继续单列待验，尚未批准生产切流。

## 复评时结论

建议继续以模块化单体为业务代码基线，保留安装时选定的两种部署方式。当前不建议发布。应先统一在线人数的可见范围、核实高可用部署的主机冗余，并让分级覆盖率门禁稳定通过。没有发现需要拆分 System、再增加一种部署方式或整体更换技术栈的依据。

本轮新增 **19 项待整改和验收，P0 三项、P1 十项、P2 六项**。按 [Q58](../adr/0001-platform-positioning.md#q58-按风险排优先级) 和受影响范围排序。P0 阻断发布，P1 在版本生产验收前完成，P2 随迭代处理，已纳入交付的前置依赖提级。任何实际失败的强制门禁都必须处理后重验。编号用于跟踪，不表示每项都是独立生产事故。

[上轮 S01–S16](Eagle-Cloud-二次复评.md) 的验收结果按原场景保留。这里复查了权限组合、迟到数据、并发失效、故障恢复和现场交付中的新增条件。**R05、R06 的物理双机验收继续待验**，不计入 T 项，未执行远端操作或生产切流。原 [P3 条件](verification/2026-12-17-P3.md) 保持不变。

## 按风险排序

| 编号 | 等级 | 可能的业务结果 | 本轮最强证据 | 验收 |
|---|---|---|---|---|
| [T01](#t01) | P0 | 同一租户中平台与租户管理员共用在线人数，先访问者决定统计口径 | 三规格应用实测 | A04、A06 |
| [T02](#t02) | P0 | 高可用切流检查会接受单副本或全部副本同节点 | 准入函数与模拟部署状态 | A14 |
| [T03](#t03) | P0 | 代码不变，租户限流测试通过，分级覆盖率仍可失败 | 强制重跑与 JaCoCo | A11、A15 |
| [T04](#t04) | P1 | 自定义范围排除本人时，上传已受理并计入额度，回执却查不到 | 三规格应用实测 | A04、A08 |
| [T05](#t05) | P1 | 租户标识非法的可解析死信在隔离前被拒绝 | 真实分派器与模拟存储 | A09、A10 |
| [T06](#t06) | P1 | 旧镜像可取回，但过期后缺少按原摘要重新验收并切回的完整入口 | 签收函数与流程对照 | A01、A14 |
| [T07](#t07) | P1 | 暂存文件或恢复台账不同，恢复对账仍可通过 | 独立 PostgreSQL 恢复库 | A08、A14 |
| [T08](#t08) | P1 | 已过期的即时全员公告仍向在线用户发送正文 | 三规格应用实测 | A06 |
| [T09](#t09) | P1 | 已读后新到的同时间或补录公告直接显示已读 | 三规格应用实测 | A06 |
| [T10](#t10) | P1 | 发布或撤回提交后，慢读仍能把旧公告快照写回缓存 | 组件时序对照 | A06、A07 |
| [T11](#t11) | P1 | 慢文件恢复会拖延预约发布与告警采样 | 默认调度器实测、任务装配 | A06、A10、A12 |
| [T12](#t12) | P1 | 文件积压采样失败后持续暴露旧值，可能漏报或无法恢复 | 指标组件与规则对照 | A08、A12 |
| [T13](#t13) | P1 | 注册事务内等待 Redis，比对和修复未受数据库查询名额约束 | 事务组件并发对照 | A07、A11 |
| [T14](#t14) | P2 | 重复角色编码返回 500，调用方无法区分冲突和系统故障 | 三规格应用实测 | A04、A15 |
| [T15](#t15) | P2 | 结果缓存模式下同键并发首调会执行两次，跨方法可能错用结果 | Starter 组件对照，当前业务未启用 | A07 |
| [T16](#t16) | P2 | 无业务键且无源事件 ID 的站内信重投会生成不同去重键 | 两次真实反序列化 | A09 |
| [T17](#t17) | P2 | 候选归档缺少审批时独立复算测试摘要所需的原始报告 | 工作流与归档路径对照 | A13、A14 |
| [T18](#t18) | P2 | 受限建档通道缺少消费者或死信监听器时清单仍通过，示例遗漏分流条件 | 内存文件清单对照 | A03、A09、A15 |
| [T19](#t19) | P2 | 小租户查在线人数仍扫描全平台会话并逐条读取 | 调用链，待容量验证 | A04、A11 |

## 验证边界

- 基线为长期运营、共享库共享表的统一 SaaS。按资源和人数选择单体或三服务，安装后固定拓扑。两种部署执行同等级业务验收，Lite、HA、三服务分别举证。
- 使用本机 `desktop-linux`，独立测试数据库、Redis、合成账号与小文件。Lite 使用本地存储，HA 使用共享对象存储配置，三服务运行 Gateway、Auth、System。定向探针只启动每种应用各一个实例。三服务的公告和 STOMP 采用仓库既有的 System 直接测试入口，建号、角色和文件经过 Gateway。本轮未重新执行多副本并发、跨机故障、全量候选流程或长稳压测。
- 探针执行完成意味着观察结果已收集。上表中的异常仍待修复。组件对照使用项目实际类，数据库、缓存或消息端以可控替身为主。部署样本由仓库的测试夹具生成。以下逐项标明实测和推断范围。
- 现有 19 个模块的 JUnit 报告合计 1,604 个默认用例，包含复用结果。两轮各强制重跑其中 6 个模块的 1,094 个用例。发布脚本 21 个用例和验证脚本 51 个用例均通过。两次强制重跑后的分级检查都失败，详见 [T03](#t03)。本次应用和组件探针为临时诊断程序，实测记录保留输入条件及脱敏结果，整改时需转为可重复执行的回归测试。
- 复评只更新文档与实测记录。没有变更生产逻辑、阈值、覆盖率基线或默认测试。

## 17 个维度逐项核对

| 维度 | 已核对的实现与约束 | 仍缺的证明及验收重点 |
|---|---|---|
| 01 底座定位与设计原则 | [部署决策](../adr/0002-dual-deployment.md)支持安装时按资源选型。单体两种配置和三服务均能启动并提供注册、公告和上传 | 共同承诺要覆盖同一账号、同一租户在不同入口下的可见数据和回执。高可用还要核对剩余故障域。T01–T04 |
| 02 技术栈与工程化 | [Gradle 工程](../../settings.gradle)、Java 25、Boot 4.2 和离线构建可用。静态和架构检查通过 | 固定延迟任务与 Servlet 虚拟线程的调度方式需分别验证。分级覆盖率会受真实时钟影响。T03、T11 |
| 03 模块划分与架构边界 | [Modulith 测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/ModulithArchitectureTest.java)和[分层测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/LayeredArchitectureTest.java)重跑。成员条件由 [tenant 的公开契约](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/query/TenantMembershipQuery.java)提供，用户域适配 | 模块依赖正确仍可能有跨模块语义差异。为运营统计与文件范围补充平台、租户、本人、指定成员的联合验收。T01、T04 |
| 04 轻量 DDD 与领域建模 | 角色数据范围在[角色聚合](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/domain/model/Role.java#L179)中校验。公告有发布、激活、撤回和过期判定 | 明确“首次投递时是否有效”和“用户何时看过”两个不同条件。验证等时、迟到及过期边界。T08、T09 |
| 05 六边形架构与依赖装配 | [文件可见范围适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/adapter/FileScopeAdapter.java)和[在线会话端口实现](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/infrastructure/adapter/OnlineSessionAdapter.java)连接上游能力 | 读取过滤、受理前校验、聚合统计要表达同一范围。低层的全表或全缓存读取不能被一个轻量端口名称掩盖。T01、T04、T19 |
| 06 数据访问与事务管理 | 租户行锁、角色唯一键、[成员存在性查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipQueryImpl.java#L40)和保留标记均在。重复创建实测只有一行 | 验证事务退出时的异常映射，慢缓存期间测实际持连。恢复对账要用同一租户和文件 ID 关联任务与元数据。T07、T13、T14 |
| 07 模块间通信与业务编排 | 注册通过 Outbox，档案与注销沿生命周期顺序处理。三服务业务探针验证了真实跨服务建档 | 核对消息分流、异常去向与消费者身份。服务间统计应约束远程响应集合的大小。T05、T16、T18、T19 |
| 08 事件驱动与异步任务 | [分派器](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/AmqpMessageDispatcher.java)对坏 JSON 有隔离，预约任务按租户激活 | 补齐合法 JSON 中业务标识无效、重复解析、慢任务挤占调度等分支。T05、T11、T16 |
| 09 API 设计与异常处理 | 测到新建角色 201、文件 201 和带 Location 的 202。角色冲突时数据库约束有效 | 核对重试、查询、元数据与业务错误码。新角色被拒时不应出现非预期 500。T04、T14 |
| 10 认证、授权与多租户 | 合成账号完成登录、切换和受限角色操作。在线列表按调用人实际区分范围 | 验证同一租户不同身份两种访问顺序和权限改变后的缓存，覆盖自定义权限不含本人。T01、T04、T05 |
| 11 通用业务模块 | 公告、文件、角色、站内信均有可运行实现。普通即时公告能收到一帧，未读从 1 变为 0 | 用业务端的可见性、正文、读位、可查回执及唯一业务记录判断成功。T04、T08、T09、T14、T16 |
| 12 缓存与基础设施 | [缓存与资源预算](../adr/0008-cache-infrastructure.md)明确限额和恢复要求，公告游标有单调写保护 | 快照、游标、结果缓存需分别验证。覆盖写后慢回填、同键并发、不同主体和结果回写失败。T01、T10、T13、T15 |
| 13 日志、监控与可观测性 | 文件耗尽指标和[告警规则](../../eagle-services/observability/prometheus/alerts.yml)已存在，原通知补送演练仍有价值 | 监控指标采样是否仍在更新，区分业务积压、读库失败、调度停顿和通知失败。死信能否检索单独验收。T05、T11、T12 |
| 14 测试与架构约束 | 默认测试、分级覆盖率、脚本用例和发布专项分别核对。三规格保留正例和反例 | 门禁应能稳定重复执行，并能拒绝刻意拿掉关键能力的测试样本。T03、T07、T18 |
| 15 部署与持续集成 | 签收验证提交、镜像、控制器代次、旧版归档和外部见证。工作流、Compose 与 Helm 静态检查通过 | 门禁要绑定最低拓扑、实际回退授权、完整恢复数据以及审批人可复核的证据。T02、T06、T07、T17 |
| 16 AI 辅助开发与代码生成 | [生成器](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java)已使用稳定生产注册身份。构建逻辑检查通过，沿用 [S14 的整仓导出证据](verification/2026-12-21-S10-S16.md) | 生成指南仍有单通道注册示例。增加带姓名和不带姓名的建档两条契约检查及直接、间接监听器缺失反例。T18 |
| 17 架构收敛与实施路线图 | [生产标准](Eagle-Cloud-生产验收标准.md)已将版本、规格、故障和外部签收分开 | 先消除范围错误、确保门禁可重复，再修复恢复与运营风险。按同一候选分别出具测试和现场见证。T01–T19，另跟踪 R05、R06 |

## P0 · 发布前必须关闭

<a id="t01"></a>
### T01　仪表盘的在线人数取决于谁先打开

[在线列表](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/application/service/MonitorApplicationService.java#L139)对平台超级管理员返回全平台会话，对普通调用人只返回当前租户会话。[仪表盘](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/application/service/DashboardApplicationService.java#L37)把这个随调用人变化的数字放进 `DASHBOARD_STATS`，键固定为 `v3`。[Redis 前缀](../../eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/util/TenantRedisKeyResolver.java#L54)区分租户，未区分这两种统计范围。

Lite、HA 配置和三服务各使用一名平台管理员和两个各有一名管理员的租户。每次先请求 `/system/monitor/online-users`，再请求 `/system/dashboard/stats`。三种规格下所有请求均返回 200，且下表结果一致。

| 租户 | 第一位调用人的列表人数 / 卡片人数 | 第二位调用人的列表人数 / 卡片人数 |
|---|---|---|
| A | 平台管理员 3 / 3 | 租户管理员 1 / **3** |
| B | 租户管理员 1 / 1 | 平台管理员 3 / **1** |

能确定的是汇总数受先后顺序影响，未观察到个人明细交叉。租户管理员可见的汇总数已超出本租户范围，按 A04 列为发布阻断项。

**关闭条件**　先统一平台选中租户后的卡片口径。建议卡片与其他租户统计保持一致，平台全局另设明确范围。让租户、统计范围和缓存键一致，处理旧缓存。交换访问顺序、切换租户、撤回权限及清缓存后，在两个实例交叉比对权威会话、列表和卡片。不得依赖先访问的管理员身份。

<a id="t02"></a>
### T02　高可用准入未要求独立节点

[部署核验](../../deploy/release/admission.py#L70)对照 Deployment 自己声明的副本数、代次、就绪和镜像，未绑定批准的最低冗余或实际调度节点。[Chart](../../deploy/helm/eagle-service/values.yaml#L51)默认自动扩缩下限为 2，默认 affinity 为空。复用 [System 样本](../../deploy/release/test_candidate.py#L298)，两个不同节点、两个同节点、一个副本、两个无节点信息的样本均通过。该结果来自内存部署对象，未检查真实集群。

**关闭条件**　适用于承诺承受单台应用机退出的 Kubernetes 部署。建议在签收中登记各服务最低副本与主机分布，检查实际 Ready 副本所在的独立故障域，拒绝不足、同宿主或信息不全的部署，验证滚动和缩容。Lite 不套用双机要求。核验通过后仍要另做授权的物理双机验证。

<a id="t03"></a>
### T03　租户限流测试依赖真实时钟，两轮分级覆盖率均失败

本机 JDK 25、Gradle 9.9.2。首次增量构建与构建逻辑分别复用 192 和 19 项任务，随后 `quality.py checks` 和 `lint` 均通过。对 Auth、System、Gateway、Monolith、AMQP、Idempotency 六模块强制重跑两次，每轮 1,094 个用例均通过，Gradle 的 JaCoCo 门禁通过，独立 `coverage_tiers.py --check` 两次都退出 1。唯一失败文件是 [TenantTrafficInterceptor](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/base/infrastructure/config/TenantTrafficInterceptor.java#L61)，[基线](../../deploy/verification/coverage-baseline.json#L45) 28/34，实际 27/34。根据[分级规则](../../deploy/verification/coverage_tiers.py#L53)，比例倒退即失败，即使仍高于新增分支目标 75%。

两份报告中，第 74 行均有一个分支命中、一个分支未命中。上次换名模板的同一行两个分支均命中，该对照仅用于定位。[测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/base/infrastructure/config/TenantTrafficInterceptorTest.java#L58)经 `preHandle` 读取真实单调时钟，跨秒就重置 `warned`。两次拒绝都得到 429 仍可能没覆盖“本秒已告警”。该门禁已影响当前提交的可复验性，未证明实际限流失效。

[R18](verification/2026-12-17-reassessment-P2.md) 已登记的逐包覆盖率差距继续跟踪。本轮 22 个包低于建议目标，其中 Starter 5 个、基础设施 13 个、应用服务 1 个、普通领域 1 个、核心领域 2 个。该数值与此次阻断发布的关键文件分支倒退分别统计。

**关闭条件**　固定窗口起点，分别构造同秒两次拒绝、下一秒拒绝、异常和异步释放、另一租户正常通过。对告警去重和计数复位做显式断言。保留原基线，干净构建、增量及连续强制重跑均需通过正式专项，检查第 74 行两个分支。

## P1 · 版本生产验收前完成

<a id="t04"></a>
### T04　文件受理和回查使用不同的数据范围

同一租户内，A 仅有一个自定义业务角色，范围只含有效成员 B。[范围配置](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L157)允许该组合。[上传](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L87)和[预留](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java#L52)允许 A 写入。[回查](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L196)和[下载](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java#L34)又按上传者是否在范围内过滤。既有[冒烟](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L785)先上传再改范围，CUSTOM 包含本人。

三种规格均观察到以下结果。第二行只在一次性库通过触发器模拟暂存提交后暂停租户，恢复为 ACTIVE 后才请求元数据，角色从未发生变化。没有测量这个场景下自动恢复完成后的下载。

| 情形 | 首次返回 | 本人查 info / 下载 | 同键重试 | 同 ID | 文件行 / 字节 / 暂存行 |
|---|---:|---:|---:|---|---|
| 正常发布 | 201 | 404 / 404 | 201 | 是 | 1 / 31 / 0 |
| 已暂存 | 202，有 Location | 404 / 404 | 202 | 是 | 1 / 31 / 1 |

**关闭条件**　建议无权跟踪本人回执时在受理前拒绝，确认数据库、对象和额度均无新增。若业务需要只写投递，提供只含进度的受限回执，不能放宽正文、下载、导出权限。三规格覆盖初次、同键、并发、恢复成功及耗尽，核对额度、访问权限和回执状态。使用该范围的客户上线前提级。

<a id="t05"></a>
### T05　可解析但租户标识非法的死信绕过留存

[分派器](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/AmqpMessageDispatcher.java#L59)在进入业务死信处理前解析租户。反序列化失败会隔离，租户解析失败则直接拒绝且不回队。[队列声明](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/config/AmqpListenerRegistrar.java#L121)默认未给最终 DLQ 配置下一跳。运行真实分派器、站内信死信监听器和模拟存储，坏 JSON 触发隔离 1 次，正文或仅头部租户标识非法均拒绝，隔离 0 次、业务失败表写入 0 次。默认拓扑存在最终无记录的风险，未在真实 RabbitMQ 上观察最终去向。

**关闭条件**　所有不可处理的最终死信需有可检索的受限记录。用真实三服务依次覆盖坏 JSON、非法正文租户、非法头部、合法全局事件、重复、存储失败与重启。核对不执行业务、原件受控留存一次、日志不含原件、有界退避且正常队列能继续，修复后可按工单核对原事件。

<a id="t06"></a>
### T06　上版归档可以取回，过期后的正式回退路径不完整

[上版导入](../../deploy/release/candidate.py#L215)可验证历史原件，S16 已实际验证旧版写入和新版读取。[签收](../../deploy/release/admission.py#L19)对实际部署仍调用[候选时效校验](../../deploy/release/candidate.py#L240)。同一合成样本分别设为当日与 40 天前，均重新生成当日有效审批和模拟见证，前者通过，后者报“候选验收已过期”。这符合当前 24 小时规则。缺口是[手册](../../deploy/release/README.md#L32)要求重新组织验收，但[候选流程](../../deploy/release/candidate.py#L326)重新构建镜像，未见指定归档的四个原摘要完成复验并取得限时回退许可的仓内流程。

**关闭条件**　保留新部署时效。对指定原摘要复验旧版与当前数据、迁移、积压事件和拓扑的兼容性，绑定来源版本、回退版本、规格、批准人和时间窗。在隔离环境从当前版实际切回模拟 40 天的旧版，再切回当前版并对账。过期许可、摘要替换及用于普通新部署均应拒绝。现场若有独立机制，接入同一验收即可。

<a id="t07"></a>
### T07　恢复对账漏掉暂存内容和保留历史

[恢复夹具](../../deploy/verification/recovery.py#L145)写入 blue/901 和 closed/902 暂存任务，文件表中是 blue/900 与 [red/902](../../deploy/verification/recovery.py#L337)。实际还原后，两条任务均无法按租户和文件 ID 关联元数据。[对账范围](../../deploy/verification/recovery.py#L310)未包含待办载荷、文件的发布状态和恢复日志。在独立恢复库中用两笔回滚事务分别改变 901 载荷、902 的 RETAINED 台账，原函数两次均返回与修改前完全相同的摘要。这是验收漏检证据，不表示备份工具已经丢失数据。

**关闭条件**　提供可关联的待发布、耗尽、永久保留和已发布样本。以租户和文件 ID 对账，比较内容摘要、对象、状态、重试、保留时间、配额和日志。内容改变、台账缺失或跨租户错配均需失败。恢复后起真实应用，确认可处理任务只发布一次、永久保留不发布、业务读写恢复，再记录 RTO。

<a id="t08"></a>
### T08　已经过期的即时公告仍广播正文

[聚合](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/Announcement.java#L80)校验结束晚于开始，对开始不晚于当前时间的公告直接走[即时事件](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/Announcement.java#L121)。预约激活会再次判断有效期。[实时监听器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/realtime/infrastructure/websocket/MessageRealtimePushListener.java#L83)收到全员事件即推送。三规格均实测开始时间为当前时间减两小时、结束为减一小时，创建 200，收到正文 1 帧，列表不可见，未读为 0。

**关闭条件**　建议新建已过期公告返回 4xx。若允许历史导入，明确禁止产生实时发布事件。分别测早于当前时间、等于当前时间、事务延迟跨过期点及正常即时、预约、撤回。未生效内容不能经实时通道出现。

<a id="t09"></a>
### T09　只比较发布时间，迟到公告会被当作已读

[读位逻辑](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L55)用截至目前已见的最大发布时间判断读位。三规格中普通公告未读 1，标记全部已读后为 0。再依次创建一条同一发布时间和一条早五分钟的有效公告，两条都在列表出现且各推送一次，未读始终为 0。提高时间精度不能区分用户操作后才提交的记录。

**关闭条件**　明确补录是否通知用户，建议以实际可见次序推进读位，展示时间独立保留。覆盖同一时刻、补录、预约生效、并发提交顺序颠倒、角色变更及旧读位升级。核对列表已读标识、未读数和推送一致，用户未见的新增内容不能被历史读位吞掉。

<a id="t10"></a>
### T10　旧读取可在提交失效之后覆盖新状态

[公告缓存](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L79)先读数据库，再无条件写快照。[提交监听器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCacheEvictionListener.java#L29)删除旧键。用真实缓存类、替身仓储与可阻塞的缓存桶，在读取空集后暂停写回，模拟新公告提交并删除缓存，再放行旧写。此时数据库 1 条，下一读 0 条，再次删除后恢复 1 条。快照最长 60 秒。撤回后的旧正文回填是同一时序的反向推断。[字典单查与批查](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java#L120)同样应复验，未宣称已在真实 Redis 复现这两条路径。

**关闭条件**　让旧代次读取不能覆盖提交后的状态。用两个实例和真实 Redis 卡住旧回填，分别执行新增、修改、撤回和回滚。核对公告列表、未读、跨租户共享字典单查与批查。补测失效命令失败后的回源预算。

<a id="t11"></a>
### T11　慢文件恢复会阻塞其他固定延迟任务

[文件恢复](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileUploadRecovery.java#L25)每批串行处理最多 32 个任务，涉及对象存储。[预约发布](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/AnnouncementPublicationJob.java#L24)与[指标采样](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileRecoveryMetrics.java#L28)也使用 fixedDelay，仓内未见为这些任务指定不同调度器。本地 Boot 4.2 开启虚拟线程的默认装配得到 SimpleAsyncTaskScheduler。阻塞一个固定延迟任务 1.35 秒后，另两个已到期的任务完成 0/2，释放后 2/2。此为调度器级证据，未度量生产对象存储阻塞时长。

**关闭条件**　隔离耗时 I/O 与时间敏感任务，限制并发和排队，保留持久租约。模拟一租户 32 个慢上传，另一租户预约公告到期，持续观察到期偏差、健康采样间隔、任务公平性、重复处理和解除故障后的收敛。短有效期公告不能只因共享执行线程被占用而错过整个发布窗口。

<a id="t12"></a>
### T12　上次成功值无法证明仍在采样

[指标采集](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileRecoveryMetrics.java#L19)首次成功采样前返回 NaN，此后失败保留上次成功值，没有最后成功时间。[规则](../../eagle-services/observability/prometheus/alerts.yml#L5)按服务取副本最大值。由真实采集类和模拟仓储做五轮对照，积压数 0、1、1、0、0，第二和第四次查询失败，暴露值为 0、0、1、1、0。抓取仍成功时，停更的零值可掩盖积压，单个陈旧正值也可拖住恢复。

**关闭条件**　暴露最近成功采样时间与失败计数，配置停更告警。业务规则区分有效样本、未知和零。覆盖首次查询失败、一个副本陈旧、全部失败、调度停顿和恢复。以实际通知回执证明无漏报、无错误恢复，并重跑 S13 的超时补送。

<a id="t13"></a>
### T13　注册事务和慢缓存的等待预算脱节

[注册](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/service/AccountApplicationService.java#L70)已在写事务内，[规则检查](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/support/BlacklistChecker.java#L44)依次核对 IP、手机号和邮箱。[权威读取](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/service/BlacklistApplicationService.java#L103)的 4 个名额在数据库查询完成后归还，当前事务还会同步比对和修复缓存。组件试验使用 Spring 事务拦截器、模拟事务管理器和阻塞缓存，8 笔注册同时处于缓存等待中，活动事务 8 笔。未实测物理持连数，也没有发现 S02 权威判定退回缓存。

**关闭条件**　缓存比对与修复从持有业务连接的时间段内移出，或采用独立、有界且可观测的处理机制。真实连接池下分别注入 Redis 慢读、慢写、故障和恢复，记录池活跃数、等待、另一租户普通读写 P95/P99 与错误率，按[生产目标](Eagle-Cloud-生产验收标准.md)判定。权威源不可用仍需明确失败。

## P2 · 迭代整改及启用条件

<a id="t14"></a>
### T14　重复角色编码形成非预期 500

[创建角色](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L45)直接保存，[迁移](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612080002__add_tenant_module_and_role_isolation.sql)由 `uk_role_tenant_code` 保证租户内唯一。三种规格实测首次新建 201，同租户再次提交 500，使用已有 admin 编码也返回 500，业务角色最终只有一行。

**关闭条件**　限定具体唯一约束，在完整事务边界映射为稳定冲突码和 409。串行与并发重复均只能成功一次，不同租户同码分别成功，其他数据库故障保留独立失败语义。同步更新 API 示例与双语错误消息。

<a id="t15"></a>
### T15　结果缓存没有同键首调互斥

[模式说明](../../eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/annotation/IdempotencyMode.java#L24)将订单等写场景列为示例。[切面](../../eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/aspect/IdempotencyAspect.java#L95)先查结果和类型，未命中就执行业务，最后分开写入两个键。[键范围](../../eagle-starter/eagle-idempotency-starter/src/main/java/com/eagle/idempotency/support/IdempotencyKeyBuilder.java#L23)未区分主体、方法和请求内容。使用真实切面、模拟缓存桶和同步屏障，两次同键首调执行业务两次，另一同返回类型方法复用该键时命中前一个方法的结果。当前仓内未发现正式业务启用该模式，不推断实际订单已重复。

**关闭条件**　正式写业务接入前提级。明确主体、操作、请求摘要、并发中和已完成状态，以及业务层唯一约束。覆盖并发首调、冲突请求、写回中断、重启、超时重投和不同主体。确认一次持久副作用或明确冲突，修订超出实际保证的示例。

<a id="t16"></a>
### T16　站内信缺少源标识时重投不稳定

[消费者](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/infrastructure/messaging/SendUserMessageConsumer.java#L64)在无业务键时使用事件 ID。[事件基类](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/event/BaseEvent.java#L48)默认生成新 ID。两份相同合成 JSON 分别经分派器解析两次，有源 ID 时得到 1 个键，无源 ID 和业务键时得到 2 个键。既有[测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/message/infrastructure/messaging/SendUserMessageConsumerTest.java#L28)重复使用同一对象。实验只计数模拟仓储键，没有证明真实用户已收到两次。

**关闭条件**　新生产方接入前提级。要求稳定源身份，缺失时拒绝并可追踪。覆盖省略、空串、空白、稳定 ID、显式业务键和修复重放。使用真实队列确认一条持久站内信、一次有效通知，缺少必要字段不能进入业务。

<a id="t17"></a>
### T17　签收人难以从归档独立复算原始报告

[候选执行](../../deploy/release/candidate.py#L336)在 runner 上读取 JUnit 并在推广前复核，随后保存报告摘要。[归档步骤](../../.github/workflows/release.yml#L184)上传 `build/candidate/`，原始 XML 位于另一目录。合成审批包中没有 XML 时，当前有效签收仍通过，符合审批侧只检查受信清单的实现。缺口在[签收前人工复核](../../deploy/release/README.md#L30)能否取得原件，不能据此断言候选没跑测试。

**关闭条件**　留存可审阅、脱敏的原始报告及其实际字节摘要，或将受控证据地址绑定到清单。隔离目录只使用下载得到的制品，即可复算并逐项对上运行号、提交、镜像和规格。删除、替换、跨批次混用应阻断签收。不得直接上传含敏感信息的容器日志。

<a id="t18"></a>
### T18　建档专用通道未被清单和生成指引完整覆盖

[发布器](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/AuthIntegrationEventPublisher.java#L51)将有姓名的注册发往专用交换机。[消费类](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/messaging/ProfileRegistrationConsumer.java)和[死信类](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/messaging/ProfileRegistrationDlqListener.java)通过继承复用处理。[清单检查](../../deploy/verification/catalog.py#L18)只识别直接继承基类的消息类型。内存过滤文件列表后，移除专用死信、移除专用消费及死信均通过，移除普通注册死信则失败。磁盘代码未改动。[Auth 规则](../../eagle-services/eagle-auth-service/AGENTS.md#L8)、[架构示例](../../.agents/rules/02-architecture.md#L178)与 [AMQP 示例](../../.agents/skills/eagle-cloud/references/amqp.md#L87)仍只展示通用通道。现有正式发布器确实实现了分流。

**关闭条件**　按消息、交换机、路由、消费组和死信路径核对装配。缺专用监听器、错误绑定或回落通用路由时专项失败。同步规则和生成示例，验证新导出项目中两种载荷去向、旧事件回放与不扩大姓名分发范围。

<a id="t19"></a>
### T19　在线人数查询的成本仍与全平台会话数相关

[Auth 登录会话读取](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineUserAdapter.java#L64)扫描全部在线键并逐条 GET、反序列化。[System](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/application/service/MonitorApplicationService.java#L139)收到完整集合后才筛选、去重。即使只是统计小租户人数，缓存未命中仍会触发该路径。S15 优化了成员分页，不覆盖在线会话。代码证据足以确认操作规模，尚无对应的失效阈值实测。扫描中途失败时适配器会返回已经收集的结果，调用端可能把不完整统计当作正常值缓存。

**关闭条件**　分别对租户与平台范围提供受限计数和分页，处理会话过期、登出、踢出、切换及索引重建。固定小租户人数，提高其他租户在线量，记录 Redis 命令数、返回字节、堆分配、P95/P99 和回源并发。确认小租户请求无需取回全部平台会话，且去重正确。中断读取时应标明统计不可用，避免缓存不完整结果。

## 整改和复验顺序

1. 暂缓生产签收。T01、T02、T03 分别验证数据范围、部署冗余和可重复门禁。T04 所涉自定义文件范围若已对客户开放，同时上提处理。
2. 先守住可追踪性，完成 T04–T07。再联测公告时间、缓存、调度与监控 T08–T12，独立给 T13 施加依赖延迟。每项保留整改前反例、整改后结果、规格和提交。
3. T14–T19 按业务接入和变更窗口关闭。对正式依赖的能力，在使用前验收。既有 HA 瞬时延迟的单次超限仍以 [S10–S16 实测](verification/2026-12-21-S10-S16.md) 为准，本轮未重新测定长稳容量。
4. 用同一候选重新执行适用的 A01–A15。跨机只在独占、允许停机且具备独立入口的环境验证。R05、R06 继续待验，单台应用主机退出后须在 5 分钟内恢复，已确认核心写入零丢失，并验证剩余主机容量与连接预算。
