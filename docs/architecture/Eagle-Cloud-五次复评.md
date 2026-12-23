# Eagle Cloud 第五次复评 · 17 个维度与验收清单

2026-12-22 · 基线 `b7ce1d24` · [本轮实测与对照数据](verification/2026-12-22-V-review.json) · [生产验收标准](Eagle-Cloud-生产验收标准.md) · [第四次复评](Eagle-Cloud-四次复评.md)

**当前进度　保持候选，暂缓生产切流。** [V01 恢复对账](verification/2026-12-22-V01.md)已通过三规格本机验收，详见[逐表数据与业务断言](verification/2026-12-22-V01.json)。[V02–V07 六项 P1](verification/2026-12-23-V02-V07.md) 已通过本机验收，候选 `4574b16f` 三批各 38 项通过，详见[逐批证据](verification/2026-12-23-V02-V07.json)。[V08–V13 六项 P2](verification/2026-12-23-V08-V13.md) 已通过本机验收，详见[实测摘要](verification/2026-12-23-V08-V13.json)。

**复评时的发现**　用当前迁移建库，分别让四份备份缺少一种关键数据，再还原到独立空库，四份都通过了现有数据库摘要比对。其中永久注销标记丢失后，迟到注册事件的第一道判断会把账号视为未注销。未观察到真实生产丢数。

按 [Q58](../adr/0001-platform-positioning.md#q58-按风险排优先级) 给出 **13 项待办，P0 一项、P1 六项、P2 六项**。其中 V07 是上轮留下的稳定性复验，其余十二项是本轮发现的整改缺口。既有 U01–U12 结论保留在原场景和版本内。下文保留复评基线和关闭条件，验收进度另行标明。优先级按影响排序，证据类型单列，未将对照实验推算成生产事故。

**R05、R06 物理双机继续单列待验。** 本轮未连接远端、未停机、未执行镜像推广。按 [Q2–Q8](../adr/0002-dual-deployment.md) 在安装时选定形态，分别验收精简单体、HA 单体和三服务。两种形态采用同等核心业务标准，不要求在线互转。共享库共享表，各租户同等级服务。

## 按风险排序

| 编号 | 优先级 | 首要影响 | 证据范围 | 验收 |
|---|---|---|---|---|
| [V01](#v01) | [P0 · 本机通过](verification/2026-12-22-V01.md) | 注销标记、角色、角色关联或邀请数据缺失时，恢复对账仍一致 | PostgreSQL 真实导出和还原 | A03、A04、A14 |
| [V02](#v02) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 三服务扩容后所需连接超过数据库上限，运行复核仍通过 | 合成部署对象及实际预算脚本 | A11、A14 |
| [V03](#v03) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 快速切回 A 后，默认租户排序仍选 B | 实际成员命令、排序器与仓储替身 | A04 |
| [V04](#v04) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 全部副本无法查询 Outbox 积压时，告警消失 | 原规则与 promtool 时序测试 | A09、A12 |
| [V05](#v05) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 审计无法区分授权名单、邀请状态变更或确认撤销操作者 | PostgreSQL 真实触发器 | A04、A05、A13 |
| [V06](#v06) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 只读运维查不清站内信的租户和失败类型，补偿方向可能选错 | 真实视图、只读角色和查询脚本 | A09、A13 |
| [V07](#v07) | [P1 · 本机通过](verification/2026-12-23-V02-V07.md) | 候选曾因业务延迟、登录超时和整组超时失败，稳定性待复验 | 沿用上轮四批记录 | A11、A15 |
| [V08](#v08) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | 两端同时标已读，第二个提交的异常映射为 500 | Hibernate、H2、应用服务和异常处理器 | A04、A15 |
| [V09](#v09) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | HTTP 依赖演练缺耗时或耗时超标，离线复算仍接受 | 合成带上版的候选报告 | A11、A14 |
| [V10](#v10) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | 固定覆盖率基线未纳入新增文件和已取得的进步 | 原仓、换名工程 XML 对照 | A15 |
| [V11](#v11) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | 内部契约台账有三处权限名不符，缺批查和租户返回样例 | 提供端、调用端、测试与文档 | A04、A15 |
| [V12](#v12) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | JPA 脚手架生成的就绪组漏掉数据库 | 生成器、两套工程的两种产物 | A13、A15 |
| [V13](#v13) | [P2 · 本机通过](verification/2026-12-23-V08-V13.md) | 跨模块读绕过下游适配，AI 规则与实际模块依赖不一致 | 源码、架构测试、规则表 | A15 |

## 证据边界

- **本轮重跑**　Java 25、Gradle 9.9.2 离线强制执行 `build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check`，192 个任务实际执行，耗时 9 分 54 秒。汇总 19 个模块默认 JUnit，1,636 项通过，失败、错误、跳过均为 0。`quality.py checks` 与 `lint` 均通过，含 55 项验收脚本、38 项发布脚本、2 项 Compose 测试及工作流、Helm、分级覆盖等检查。
- **本轮对照**　使用无网络临时 PostgreSQL 16、promtool 3.15.0、H2 2.5.252、现有 Java 类及合成测试数据。对已有 Acme 导出目录复跑 55 项验收脚本和 38 项发布脚本。未重新导出工程、启动完整业务集群或向值班人员发通知。
- **本轮复核的旧证据**　从 [U10–U12 记录](verification/2026-12-22-U10-U12.json) 取清单摘要，对照原始 JUnit 并独立复算 9 份脱敏 XML。候选 `2ff657af` 至本次基线只改了 5 个文档文件。故障 3、精简单体 4、HA 单体 4、三服务 27 项与原批次相符，未计为本轮新跑。`promoted=false`。本次未验证正式上版回退、生产容量、月度可用性或现场灾备。
- **风险分级**　P0 直接阻断发布，P1 在版本生产验收前完成。P2 随相关功能迭代，若该能力已是上线前置则提级。下文的复跑次数是建议的关闭条件，既有时间和容量门槛保持不变。

## 17 个维度逐项核对

| 维度 | 核对依据和有效约束 | 剩余问题与应验行为 |
|---|---|---|
| 01 底座定位与设计原则 | [定位](../adr/0001-platform-positioning.md)和[部署决策](../adr/0002-dual-deployment.md)按长期运营、选定一种形态和统一业务目标约束交付 | V01、V02。以恢复后的账号状态和承诺容量验收每种规格，保持应用进程故障 5 分钟内恢复、已确认核心写入零丢失 |
| 02 技术栈与工程化 | [构建约定](../../build-logic/src/main/groovy/eagle.java-conventions.gradle)与[模块清单](../../settings.gradle)经强制编译、静态检查和覆盖率验证 | V07、V10。分别记录冷启动和运行期耗时，以本次通过的文件清单验证下一次变更；无须据此更换技术栈 |
| 03 模块划分与架构边界 | System 分层 20 项、Modulith 10 项通过。[模块地图](../../eagle-services/docs/service-modules.md)列明公开接口 | V13。公开包可见性和调用层次分别验证，允许的查询应经本模块适配器进入 |
| 04 轻量 DDD 与领域建模 | [成员排序](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipOrdering.java#L22)与[消息已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/domain/model/UserMessage.java#L89)有显式领域语义 | V03、V08。以最后一次成功选择及重复已读的可观察结果约束模型，覆盖并发交错 |
| 05 六边形架构与依赖装配 | [生产路由测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/contract/ProductionMessageRoutesTest.java)验证实际监听器；[授权适配器](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/RemoteAuthorizationAdapter.java#L55)区分指定与默认租户 | V03、V12、V13。按能力验证适配、发现和就绪条件，核对两种部署形态下的授权结果 |
| 06 数据访问与事务管理 | [租户共享锁](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantAvailabilityQueryImpl.java#L55)、版本列和数据库审计触发器分别保护不同边界 | V01、V05、V08。恢复后查真实业务关系，提交冲突与审计回滚分别验收 |
| 07 模块间通信与业务编排 | [授权解析](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AuthorizationQueryApplicationService.java#L119)会先触达成员再读角色；内部接口双边各 7 项通过 | V03、V11。查询与切换成功分开，旧客户端、单体调用和 HTTP 入口应产生相同业务结果 |
| 08 事件驱动与异步任务 | [事件清单](verification/P1-inventory.md)覆盖注册、注销、冲突及重投。保留 U10 并发与 U11 生产装配证据 | V01、V04、V06。验证恢复后迟到事件、不可测积压和失败处置，区分发布成功与消费完成 |
| 09 API 设计与异常处理 | [错误处理器](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/handler/GlobalExceptionHandler.java#L204)与[内部契约](../contracts/internal/README.md)已有回归 | V08、V11。并发已读返回稳定结果，方法、路径、授权名和非空租户样例均由测试锁定 |
| 10 认证、授权与多租户 | [租户决策](../adr/0007-multi-tenancy.md)要求可信目标、及时撤销及可审计。沿用上一轮会话索引和撤权结果 | V01、V03、V05。恢复后重新登录，比对成员和角色；区分最近选择错误和越权，未观察到跨租户越权 |
| 11 通用业务模块 | 复核角色、邀请、站内信、公告和文件路径。上次公告回执、文件恢复通过的具体范围见 [U04–U09](verification/2026-12-22-U04-U09.md) | V01、V05、V06、V08。对照补偿工单、已读结果和归档后的变更记录 |
| 12 缓存与基础设施 | [缓存复算](../../deploy/verification/cache_evidence.py)按区域和来源核对，三规格各五行通过。[连接计划](../../deploy/verification/host_drill.py#L60)含滚动增量 | V02、V09。验收实例池实配、扩容预算和外部调用时限，避免只校验缓存一类数值 |
| 13 日志、监控与可观测性 | [审计操作](../../deploy/operations/README.md#3-关键审计)和[指标规则](../../eagle-services/observability/prometheus/prometheus.yml)均已接入 | V04–V06。数据不可用、真实恢复、操作意图及处置结果应分别可查 |
| 14 测试与架构约束 | [分级覆盖](../../deploy/verification/coverage_tiers.py)、架构测试及候选 XML 均可复算 | V07–V10、V13。用异步采样、并发和负例验证门禁灵敏度，保持失败批次独立 |
| 15 部署与持续集成 | [发布工作流](../../.github/workflows/release.yml#L119)按摘要验收四个镜像，[运行复核](../../deploy/release/admission.py)检查实例、节点及归属 | V01、V02、V07、V09。发布和回退都要能复算容量与关键指标，缺项时停止 |
| 16 AI 辅助开发与代码生成 | [生成器](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L631)和[工程指引](../../AGENTS.md)有配套校验，既有换名样本可用 | V11–V13。生成一个带 JPA 的服务和一个跨模块查询，端点契约、就绪行为、依赖方向都须可验证 |
| 17 架构收敛与实施路线图 | [路线图](Eagle-Cloud-架构演进路线图.md)区分工程验收和正式交付；[P3 触发条件](verification/2026-12-17-P3.md)继续适用 | V01–V13 本机通过。现场对账、回退、双机、容量各自签收，不用累计本机通过数代替 |

## P0 · 发布阻断

<a id="v01"></a>
### V01　恢复对账遗漏账号终态和租户授权关系

**整改进度**　[本机验收通过](verification/2026-12-22-V01.md)。[共享 SQL](../../deploy/verification/recovery_inventory.sql)自动枚举业务表，源库与还原库逐表比对。三规格均已执行注销后旧注册重投、新会话授权、邀请与后续写入复验。

**整改前实测**　基线 `b7ce1d24` 的 `deploy/verification/recovery.py` 按固定清单计算并比较数据库摘要。临时 PostgreSQL 16 分别执行当前 Auth、System 全部迁移。保持 Auth 不动，预置一个已注销账号、一个租户、一名成员、一个角色、一条关联和两份邀请。用 `pg_dump -Fc` 导出，负例每次只加一个 `--exclude-table-data=public.<表名>`，保留表结构、审计及其他数据。每份用 `pg_restore --exit-on-error` 还原到新库，对 System 切换查询库名后调用原函数。

| 备份内容 | 缺失表的行数变化 | 两库摘要比对 |
|---|---|---|
| 完整备份 | 无 | 一致，正对照 |
| 缺 `sys_account_lifecycle` 数据 | 1 → 0 | 一致，漏报 |
| 缺 `sys_role` 数据 | 1 → 0 | 一致，漏报 |
| 缺 `sys_tenant_member_role` 数据 | 1 → 0 | 一致，漏报 |
| 缺 `sys_tenant_invitation` 数据 | 2 → 0 | 一致，漏报 |
| 缺 `sys_tenant_member` 数据 | 1 → 0 | 不一致，正确拒绝 |

**影响**　[账号生命周期适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/persistence/JdbcAccountLifecycleAdapter.java#L18)在缺行时先插入 `deleted=false`。复制该 SQL 到可回滚事务中，缺标记后的锁定查询确实返回 false。此时[注册消费](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L74)若又查不到用户，会进入建档分支。恢复后的错误身份状态可能随重放继续扩散，故按 P0 处理。实验覆盖的是错误恢复能否被检出。正常全库导出对照通过，未运行真实业务的恢复后重放。

**关闭条件**　由数据所有者列出应恢复、可重建及明确排除的表和依据，至少补入上列四表，复查用户、字典、客户端、授权同意及重建状态的覆盖。完整备份通过，缺行、同数量错值、租户错配均拒收。恢复后重放已注销账号的旧注册，断言账号档案和成员不重建。用新会话核对 A/B 角色、邀请可用性及后续写入。三规格在同一候选上保留逐表差异摘要、业务断言和恢复耗时，失败时停止恢复切流。

## P1 · 生产验收前完成

<a id="v02"></a>
### V02　三服务的运行复核没有检查扩容后的连接预算

**实测**　[三服务签收](../../deploy/release/admission.py#L28)只接收最低实例和节点数，[HPA 复核](../../deploy/release/admission.py#L233)只在单体策略下核对上限。[示例计划](../../deploy/verification/host-drill.example.json)让 Auth、System 共用上限 100、预留 20 的数据库，两个服务各 2 副本、每池 20、无滚动增量。用 [rollout 夹具](../../deploy/release/test_candidate.py#L397)生成两节点 Deployment、ReplicaSet、Pod 和 HPA，同步变更对应计划。下表只调用 `verify_rollout`、`verify_autoscaling`、`check_plan`，未申请现场资源。

| 只改 System 一项 | 所需连接含预留 | 工作负载和 HPA 复核 | 容量计划 |
|---|---:|---|---|
| 原配置 | 100 | 接受 | 接受 |
| HPA 上限 2 → 3 | 120 | 接受 | 拒绝 |
| `maxSurge` 0 → 1 | 120 | 接受 | 拒绝 |
| `DB_POOL_MAX` 20 → 30 | 120 | 接受 | 拒绝 |

**关闭条件**　签收时明确各池所在数据库、每池上限、扩缩上限、滚动增量、后台连接与预留。按同一数据库汇总，不把分库和共库混算。部署与回退核对控制器、Pod 生效配置、HPA 和实际 Hikari 池。上述越界例全部拒收，预算足额的固定与弹性部署均通过，保留单体已有校验。现场容量另归 R06。

<a id="v03"></a>
### V03　最近成功切换的租户可能没有成为默认落点

**实测**　按[成员选择约定](../superpowers/specs/2026-12-08-multi-tenancy-design.md#L367)，无指定租户时优先最近活跃的可用成员。用已编译的 [touchLastActive](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipCommandImpl.java#L140) 和[排序器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipOrdering.java#L22)，仅用内存仓储提供同一账号两份活跃成员，间隔 20 毫秒触达 A、B、A。三次默认结果为 A、B、B，仓储只保存了 A、B。按单个成员节流一分钟会略过最后一次切回。

**影响**　两个租户都是合法成员。用户预期回到 A，后续无显式租户的登录可能选择 B。[授权 GET](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/interfaces/controller/internal/AuthorizationInternalController.java#L34)也调用[解析服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AuthorizationQueryApplicationService.java#L126)，先以独立事务写活跃时间，再加载角色，写入与最终登录成功没有绑定。本轮未通过 HTTP 复现实发令牌。

**关闭条件**　将普通授权查询与成功选择的记录分开。跨租户切换不能被同租户节流吞掉。三规格同一账号在 60 秒内 A→B→A 后重新登录默认选 A。纯查询、失败登录或切换、重试和乱序完成不改写已确认的最近选择。验证同租户高频访问仍能限写，已失效成员不参与默认选择。

<a id="v04"></a>
### V04　Outbox 查询中断被告警规则当成积压解除

**实测**　[指标实现](../../eagle-starter/eagle-outbox-starter/src/main/java/com/eagle/outbox/OutboxMaintenance.java#L126)在没有待投递记录时返回 0，数据库查询失败时返回 `NaN`。[现有规则](../../config/prometheus/eagle-outbox.rules.yml#L4)只判断最老等待是否大于 300 秒。原样复制规则，使用 `promtool test rules` 输入两副本 401 和 405 秒，随后两者都变为 `NaN`，最后恢复到 0。两个抓取目标始终 `up=1`。第 3 分钟延迟告警为 1，第 6 分钟该规则组的触发数为 0，此时还没有有效零值。第 10 分钟确实为 0。测试输入与规则摘要见[实测数据](verification/2026-12-22-V-review.json)的 V04。

**关闭条件**　明确记录成功采样时间和失败次数。分别验证单副本异常、全部异常、序列缺失、有效值仍积压和有效零值。全体未知时要能告警，既有积压不得误报恢复。保留已发生的投递失败告警，核对安装和服务维度，避免相互抵消。使用隔离 Prometheus、Alertmanager 与接收端验证触发和恢复回执。本次只实测规则状态。

<a id="v05"></a>
### V05　关键审计有记录，但缺少足以复核的变更事实

**实测**　[System 允许记录的字段](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612190002__change_audit_context.sql#L9)保留 `data_scope`，未包含自定义名单、邀请撤销和接受状态。设置模拟操作人及请求 ID 后，分别把 CUSTOM 的单个对象从 72 换为 73、撤销一份邀请、接受另一份邀请。三条 `sys_change_history` 都记录为 UPDATE，操作人存在，变更前后 JSON 均相等。对照组把租户配额从 5 改到 6，前后不同。[Auth 删除授权的触发器](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612170001__operational_evidence.sql#L25)即使事务已设置模拟操作人，删除记录的 `actor_id` 仍为空。

**关闭条件**　按 [Q30](../adr/0007-multi-tenancy.md#q30-审计按后果分级)定义变更动作、受控差异和请求关联。区分人工撤销、后台清理和用户主动退出。角色范围变更、接受、撤销、工作人员强退在提交、回滚、归档后均能按记录区分和定位责任人；失败回滚不留成功记录。不得把凭据、邀请原件或完整请求体写入审计。保留历史空值的真实含义。

<a id="v06"></a>
### V06　站内信冲突与普通投递失败在运维入口无法区分

**实测**　[新迁移](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612220001__message_delivery_failure_kind.sql)已区分 `INTENT_CONFLICT` 和 `DELIVERY_FAILED`，[只读视图](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612170001__operational_evidence.sql#L73)与[运维查询](../../deploy/operations/consumer.sql)仍固定返回 FAILED，缺少租户和失败分类。向不同租户写入相同来源 ID、相同次数的两条不同分类记录，由仅有视图查询权的角色执行手册脚本，两行六列完全相同。此情形可能来自不同租户使用相同的来源键。

**影响与关闭条件**　[手册](../../deploy/operations/README.md#L23)建议沿用原键补发，[System 说明](../../eagle-services/eagle-system-service/README.md#L40)要求冲突先核实原意图。统一供值班人员使用的入口，按许可范围定位租户、稳定来源和分类，区分原意重投与需人工决定的新投递。相同 ID 跨租户、重复冲突、同源先失败再发生冲突分别验证。原始载荷、业务键、标题和正文不进入查询结果，不向普通只读角色授予原表权限。

<a id="v07"></a>
### V07　候选在相同门槛下的可重复性仍待验收

**沿用证据**　[上轮记录](verification/2026-12-22-U10-U12.md#回归与复跑)记录了两次不同的失败，精简单体 R07 读 P95 为 315 毫秒，三服务登录 POST 在 10 秒时超时。补充重建后的注册检查后，第三批通过 37 项，最后一项运行中触发[三服务 20 分钟总时限](../../eagle-services/eagle-smoke-test/build.gradle#L128)。同一提交的第四批三服务耗时 14 分 19 秒，四组 38 项通过。前两批与后两批代码有别，不据此估计失败率。注册检查已补，超时根因仍未证明。

**关闭条件**　建议在固定 CPU、内存、磁盘和 Docker 资源的独占执行器上，用同一提交及相同镜像摘要，冷启动一次、预热后连续两次，逐批独立跑全套。保留容器启动和注册、单请求、连接等待、GC、磁盘、换页及任务耗时。业务延迟门槛、10 秒请求和 20 分钟整组预算均保持。中断也应留下当前阶段、最后完成用例和资源数据。若仍有超限，定位主耗时后重验，不能跨批合并通过项。

## P2 · 随迭代整改

下列实测和静态核对保留原复评发现。整改后的结果见 [V08–V13 本机验收](verification/2026-12-23-V08-V13.md)。

<a id="v08"></a>
### V08　重复标记同一封站内信已读可能返回 500

**实测**　[单条已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/application/service/MessageQueryApplicationService.java#L37)先查消息再保存。写入保护使用租户共享锁，不能串行化同一消息的两次标记。[聚合根](../../eagle-starter/eagle-data-jpa-starter/src/main/java/com/eagle/datajpa/base/BaseAggregateRoot.java#L64)有乐观锁版本。使用真实应用服务、实体、Hibernate 和 H2，仓储替身仅把查询和保存转给各自会话，省去租户保护。两个事务均在版本 0 调用标记后依次提交。第二次报 `OptimisticLockException`，直接交给[通用异常处理器](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/handler/GlobalExceptionHandler.java#L204)得 500。再串行调用成功，最终已读、版本 1。尚未验证 PostgreSQL 双副本的实际 HTTP 返回。

**关闭条件**　同租户、本人、同一封信重复确认应有稳定的成功语义。可采用按租户、收件人、消息和未读条件更新，未更新时区分已读、缺失和非本人。用真实 PostgreSQL 两连接和两副本验证单条对单条、单条对全部交错，无 5xx，同一条消息的未读计数只扣一次。保持原有身份校验及缺失处理。

<a id="v09"></a>
### V09　依赖超时的实测值没有进入报告复算判据

**实测**　[故障探针](../../eagle-services/eagle-smoke-test/src/failureSmokeTest/java/com/eagle/smoke/DependencyBudgetSmokeTest.java#L72)要求 POST 小于 3,000 毫秒、GET 为 3,500–5,500 毫秒，分别输出 `elapsedMs`。[采集器](../../deploy/verification/evidence.py#L70)核对方法，[候选校验](../../deploy/release/candidate.py#L188)核对次数和恢复状态。使用带上版的[合成夹具](../../deploy/release/test_candidate.py#L23)，每次重新生成原始报告、脱敏归档及清单并运行 `validate_release` 和 `review_reports.review`。按 GET / POST 顺序，4,200 / 1,500 通过；两者均缺、0 / 2,999、60,000 / 60,000、5,501 / 3,000 也全部被接受。Java 运行时断言仍有效，未动已签收原件。

**关闭条件**　采集、生成、发布和离线复算使用一致的字段和时间判据。缺项、重复、类型不符和越界均拒绝。GET 两端点及 POST 2,999/3,000 分别做边界测试，保留次数、恢复状态和归档字节校验。若本次签收依赖独立时间复算，则先于该签收关闭。

<a id="v10"></a>
### V10　固定的关键文件覆盖率基线遗漏后续改进

**实测**　[基线](../../deploy/verification/coverage-baseline.json#L2)仍为 `d88f572c` 的 68 个文件，当前 69 个，其中 18 项计数与旧值不同或新增。使用[实际比较函数](../../deploy/verification/coverage_tiers.py#L53)分别在内存副本去掉当前 4/4 的 `RedisBlacklistCacheStore`，或将 `TenantTrafficInterceptor` 从 29/34 改回 28/34。旧基线两次均报告 0 个异常，按本次实测比对各报 1 个。已有 Acme 导出工程复现同样差异。当前源码和测试覆盖未发生上述退步。

**关闭条件**　分别审核 18 处变化，明确固定最低线与上次已接受结果的关系。经审查纳管新文件后，原仓和换名工程各自拒绝两个退步样本，保留新增分支目标、删除改名检查及原有更高门槛。禁止在待测提交内自动用现值刷新对照。

<a id="v11"></a>
### V11　内部 API 台账与双方代码不一致

**静态核对**　[内部台账](../contracts/internal/README.md#L28)给授权读取写了 `SCOPE_internal.authz.read`，两条用户同步写了 `SCOPE_internal.users.sync`；[System 配置](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/base/infrastructure/config/SystemSecurityConfig.java#L30)和 [Auth 声明](../../eagle-services/eagle-auth-service/src/main/resources/application.yml#L32)对应 `SCOPE_authorization.read` 与 `SCOPE_users.sync`。台账还漏了 [POST 批查](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/interfaces/controller/internal/AccountBlacklistInternalController.java#L48) `/internal/account-blacklist/batch`。[授权样例](../contracts/internal/system-authorization-view.json)只覆盖无租户形式，[返回类型](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/interfaces/dto/response/AuthorizationView.java#L22)另支持非空租户。现有运行配置的这些权限名彼此一致，不能把文档差异当作线上拒绝。

**关闭条件**　按真实调用更新清单，兼容原样例并新增非空租户、批查请求和响应。两端契约测试核对方法、完整路径、授权名与字段。逐项改变一个字段，确认门禁拒绝。旧客户端无租户和新客户端指定租户分别回归。

<a id="v12"></a>
### V12　新建 JPA 服务的就绪组没有数据库检查

**静态核对**　[脚手架](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L631)按功能生成数据源，但就绪组恒为 `readinessState,redis`，[生成的测试](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L834)还要求该固定值。原仓及 Acme 现有产物各一份完整模板、一份最小模板，均相同。现役 [Auth](../../eagle-services/eagle-auth-service/src/main/resources/application-prod.yml#L50) 和 [System](../../eagle-services/eagle-system-service/src/main/resources/application-prod.yml#L53) 均含 `db`。生成配置不会把数据库单独故障纳入这组检查，未实测生成服务的断库响应。

**关闭条件**　按实际必需依赖生成就绪项。原仓和换名工程重新生成 JPA 与最小服务，断开数据库验证依赖数据库的实例就绪从 200 到 503，恢复后回到 200，存活端点持续正常。无 JPA 时无多余数据库依赖，生成测试跟随功能组合。

<a id="v13"></a>
### V13　跨模块读的依赖位置和 AI 开发指引未对齐

**静态核对**　[模块决策](../adr/0004-module-boundaries.md#L20)要求同步读经下游端口和适配层。`userrole` 的[用户服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserApplicationService.java#L9)、[角色服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L13)、[授权服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AuthorizationQueryApplicationService.java#L6)有四处直接导入 `tenant.query` 类型，[初始化器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/config/RoleDataInitializer.java#L7)另有一处。使用了公开接口，现有模块检查通过，但未约束下游接入位置。

[AI 规则](../../.agents/rules/02-architecture.md#L38)又把 file、message 列为完全隔离。[文件声明](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/package-info.java#L19)允许 `userrole::query` 和 `tenant::query`，[消息声明](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/package-info.java#L26)允许 `tenant::query`。[服务地图](../../eagle-services/docs/service-modules.md#L26)已有对应的合法关系。本次规则校验仍通过。

**关闭条件**　参照[下游适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/MemberUserReadAdapter.java)隔离查询，初始化路径明确归属，保留已决策的强一致写协同。增加应用层直接依赖上游查询类型的反例，按实际模块声明校对规则、Skill 和换名产物。正例运行成员分页、角色、授权和初始化，确认无额外远程写或事务边界变化。

## 实施与验收顺序

1. **先保护恢复决策。** V01 本机已验，现场由数据与发布维护者复验。缺失任一关键数据时应能指出受影响表或业务不变量。未通过前不能仅凭原摘要批准恢复切流。
2. **再收敛生产条件。** V02–V07 已在本机验收，部署方仍需核对现场数据库归属、签收配置和运维角色授权。以同一候选核对业务、审计、告警和容量，分开记录运行断言和人工签收。
3. **按接入范围落实工程整改。** V08–V13 已通过本机专项和换名工程验证。新服务、独立复算或相应业务即将交付时，把相关项列为该次上线前置。按 [A01–A15](Eagle-Cloud-生产验收标准.md#2-共用验收场景) 留下通过和失败证据。
4. **现场单列。** R05、R06 仍需独占、允许停机的应用双机、独立入口与维护窗口。按[演练手册](../../deploy/verification/host-drill.md)在 HA 单体与三服务分别核对两个退出方向、5 分钟内稳定恢复、已确认核心写入零丢失、剩余实例读写分位和连接余量。精简单体验进程重启与备份恢复。现有本机测试均不抵扣物理主机结论。
