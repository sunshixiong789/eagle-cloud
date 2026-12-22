# Eagle Cloud 第四次复评 · 17 个维度与验收清单

2026-12-22 · 评审基线 `d6d82146` · [本轮实测与对照数据](verification/2026-12-22-U-review.json) · [生产验收标准](Eagle-Cloud-生产验收标准.md) · [第三次复评](Eagle-Cloud-三次复评.md)

**整改进度**　[U01–U03 三项 P0](verification/2026-12-22-U01-U03.md) 已通过本机验收，四组 38 项在本地候选镜像上复跑通过，[独立复算结果](verification/2026-12-22-U01-U03.json)与候选一致。[U04–U09 六项 P1](verification/2026-12-22-U04-U09.md) 已通过本机验收，[实测记录](verification/2026-12-22-U04-U09.json)列出三规格逐副本结果。[U10–U12 三项 P2](verification/2026-12-22-U10-U12.md) 已通过本机验收，四组 38 项同批通过，[脱敏报告复核](verification/2026-12-22-U10-U12.json)拒绝 27 个错误样本。保持候选状态，暂停生产切流。下文保留原评审基线的发现和关闭条件。

**原评审**　本轮新增 **12 项**，按 [Q58](../adr/0001-platform-positioning.md#q58-按风险排优先级) 分为 P0 三项、P1 六项、P2 三项。最先处理租户可见范围、单体部署与存储配置、必跑冒烟失败。每个编号按同一根因计一次。P0 阻断相关发布，P1 在版本生产验收前关闭，P2 随迭代处理，成为交付前置时提级。

范围沿用长期运营的统一 SaaS、共享库共享表、租户同等级保障。按规模和资源在安装时选定部署形态，分别验证精简单体、HA 单体和 Gateway／Auth／System 三服务。同形态内升级和回退纳入验收，不要求部署形态在线互转。

**R05、R06 物理双机继续单列待验**，未计入 U 项。未连接远端、停用物理主机或执行推广。已完成的 [T01–T03](verification/2026-12-21-T01-T03.md)、[T04–T13](verification/2026-12-21-T04-T13.md)、[T14–T19](verification/2026-12-22-T14-T19.md) 保留原场景的本机结论。[P3 启动条件](verification/2026-12-17-P3.md) 沿用原决策。

## 按风险排序

| 编号 | 级别 | 需要整改和验收的问题 | 本轮依据 | 关联验收 |
|---|---|---|---|---|
| [U01](#u01) | P0 · 本机通过 | 租户 A 的两个用户列表会随成员在租户 B 登录而变化 | 三规格真实 HTTP | A04、A06 |
| [U02](#u02) | P0 · 本机通过 | 单体副本数、存储和数据库预算未绑定部署规格，多副本本地盘配置能通过检查 | 真实 Helm 渲染、模拟运行对象 | A08、A11、A14 |
| [U03](#u03) | P0 · 本机通过 | 必跑三服务冒烟等待已删除的文件告警日志，无法完成工单与下载验收 | 正式测试失败，独立对照 | A08、A12、A14 |
| [U04](#u04) | P1 · 本机通过 | 恢复对账识别不了五种消息、已读和待办数据差异 | PostgreSQL 备份及独立恢复库 | A06、A09、A14 |
| [U05](#u05) | P1 · 本机通过 | 会话撤销后清理中断，同页其他在线用户也无法查看，计数仍含撤销项 | Redis 脚本中间状态 | A05、A07 |
| [U06](#u06) | P1 · 本机通过 | 较早的全部已读请求晚完成，删除较新请求已确认的回执 | 真实应用服务与领域对象，模拟仓储 | A06、A10 |
| [U07](#u07) | P1 · 本机通过 | 账号反查集合保留自然过期会话，批量撤销工作量随历史登录增长 | Redis 自然到期、调用链 | A05、A11 |
| [U08](#u08) | P1 · 本机通过 | 旧版写入后再升级或租户索引丢失，仍可能以就绪状态返回零人 | Redis 原件和索引对照、回退流程 | A01、A07、A14 |
| [U09](#u09) | P1 · 本机通过 | 重复管理地址可以计作不同副本或不同服务，掩盖实际就绪缺口 | 可用性探针函数、模拟响应 | A12、A13 |
| [U10](#u10) | P2 · 本机通过 | 站内信同键异义与正常重投走同一跳过分支 | 发送应用服务对照 | A09 |
| [U11](#u11) | P2 · 本机通过 | 建档监听器未在生产装配时，原仓和导出模板的路由清单仍可能通过 | 原仓和导出工程内存变体 | A03、A09、A15 |
| [U12](#u12) | P2 · 本机通过 | 缓存证据缺实测剩余时间或超过目标，离线复核仍接受 | 合成候选、实际归档与校验函数 | A06、A07、A14 |

## 核查方法与边界

- **构建和质量检查**　Java 25、Gradle 9.9.2 离线执行 `build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check`，192 项均为最新。读取 19 个模块的默认测试 XML，1,626 项通过。另执行 `python3 -B deploy/release/quality.py checks` 和 `lint`，含架构清单、覆盖率、Redis 兼容、发布和验收脚本、工作流、Compose、Helm。默认构建与显式冒烟分开统计。
- **实跑与继承**　重新执行三服务 `smokeTest --tests '*ProductionSmokeTest'`，16 项中 15 项通过、1 项失败。另用独立探针按三规格走双租户成员流程。启动前比对上一轮各 4 项 MultiTenancySmokeTest 的 XML 摘要，全部与 [归档](verification/2026-12-22-T14-T19.json) 相符。`24fae6cd` 到本次基线仅有文档变化。未重复计算为本轮新跑的 12 个用例。
- **对照实验**　仅用本机 Docker Desktop、合成账号和临时数据。Redis、PostgreSQL 单项实验使用无网络容器。组件替身、清单变体和模拟 Kubernetes 对象用于检验边界，未据此认定线上已有损失。未跑正式候选镜像推广、整月可用性、全量容量长稳或真实值班通知。

## 17 个维度逐项核对

| 维度 | 已核对的实现与有效约束 | 剩余风险与验收重点 |
|---|---|---|
| 01 底座定位与设计原则 | [部署决策](../adr/0002-dual-deployment.md)允许按安装规模选型，多实例要求共享文件。三种规格均可用相同业务流程核查 | U01、U02。规格要约束运行配置，单副本、进程退出和主机退出分别签收 |
| 02 技术栈与工程化 | [工程清单](../../settings.gradle)、离线构建、静态检查和打包通过。显式容器任务有独立入口 | U03、U12。保留现有技术栈，按发布实际执行的测试集核对结果 |
| 03 模块划分与架构边界 | [用户应用服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserApplicationService.java#L171)先按成员取页，再由账号端口补充。结构检查能约束依赖方向 | U01、U11。需要补充跨模块查询范围与实际监听器注册的行为验证 |
| 04 轻量 DDD 与领域建模 | [读位实体](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/UserAnnouncementCursor.java#L44)以可见 ID 表达已读。消息业务键在租户内唯一 | U06、U10。验证重复确认不会倒退，同一业务意图才能视作普通重投 |
| 05 六边形架构与依赖装配 | [在线批查](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/interfaces/controller/internal/OnlineUserInternalController.java#L73)与[文件适配器选择](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java#L39)都依赖入口传入正确条件 | U01、U02。单体和 HTTP 适配都要传递查询范围，运行环境缺少必需的共享存储时拒绝就绪 |
| 06 数据访问与事务管理 | [租户共享锁](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantAvailabilityQueryImpl.java#L55)可与其他写请求并存。恢复演练已能识别文件元数据变化 | U04、U06。补充跨请求顺序和非文件数据的恢复反例，核对真实事务提交结果 |
| 07 模块间通信与业务编排 | [账号查询适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/remote/UserRoleAuthClientFacade.java#L93)按批组装，文件工单有重复调用约束 | U01、U03、U05。分别验收远程降级、部分提交和重试后的最终状态 |
| 08 事件驱动与异步任务 | [投递清单](verification/P1-inventory.md)区分建档通道、异常隔离和重投。三服务注册重试及注销重放冒烟通过 | U04、U10、U11。验证恢复后的待办可继续消费，同键异义能追踪，缺失生产监听器会阻断 |
| 09 API 设计与异常处理 | [上传状态测试](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java#L408)核对 202、Location、409 和业务码。用户页返回 online 与 loginStatus | U01、U03、U05。多入口同口径，区分已离线和查询不可用，保留原错误契约 |
| 10 认证、授权与多租户 | [监控查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/operations/application/service/MonitorApplicationService.java#L44)区分平台和租户。主动撤销冒烟通过 | U01、U05、U07。复核多成员身份、撤销中断、历史会话增长与撤权时限 |
| 11 通用业务模块 | 文件恢复有持久任务，公告有收件回执，站内信有租户去重键。分别检查了读取、重试和恢复流程 | U02–U04、U06、U10。每项以可下载原文、已读集合、消息行及通知次数验收 |
| 12 缓存与基础设施 | [在线索引](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineIndexScripts.java#L30)按平台和租户组织，快照有版本治理。正常分页和过期路径已有覆盖 | U05、U07、U08、U12。补测局部缺键、旧写入、自然到期和 TTL 实测证据 |
| 13 日志、监控与可观测性 | [恢复指标](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileRecoveryMetrics.java#L26)与[告警规则](../../eagle-services/observability/prometheus/alerts.yml#L5)区分采样过期和积压 | U03、U09。告警送达和恢复须验证接收回执，核对每个服务真实独立目标 |
| 14 测试与架构约束 | ArchUnit、Modulith、JaCoCo 默认结果通过，69 个关键文件无分支退步。按包建议目标仍有 22 个缺口 | U03、U06、U11、U12。保留 [R18](verification/2026-12-17-reassessment-P2.md) 跟踪，补上跨请求和装配反例 |
| 15 部署与持续集成 | [候选流程](../../deploy/release/candidate.py#L401)按任务收集报告，Kubernetes 复核镜像、节点、归属和 HPA 下限 | U02–U04、U08、U12。把存储实配、回退再升级与恢复后业务对账纳入同一候选 |
| 16 AI 辅助开发与代码生成 | [工程规则](../../AGENTS.md)和[消息示例](../../.agents/skills/eagle-cloud/references/amqp.md)已有约束。复查最近一次换名导出项目的实际清单 | U10、U11。新增示例要显式说明业务键范围，在生成工程中验证生产装配与负例 |
| 17 架构收敛与实施路线图 | [技术债清单](Eagle-Cloud-技术债清单.md)区分历次整改和外部签收。本轮同步纠正架构首页滞后的 T 项进度 | 先处理三个发布阻断，再收敛数据、会话与监控风险。R05、R06 保持双机待验 |

## P0 · 发布阻断

<a id="u01"></a>
### U01　成员在其他租户活动，当前租户用户列表显示在线

**实测**　在 A 建管理员和普通成员，让该成员同时加入 B。只用 A 管理员查询 `/system/users`、`/system/users/query` 和 `/system/monitor/online-users`。三规格中两个列表均返回 2 名成员，结果如下。测试成员登录时先建立账号会话，再切换到 B，此时从未切入 A。

| 观察时点 | A 监控人数 | A 成员列表两接口的目标状态 | 按 A 会话应显示 |
|---|---:|---|---|
| 目标未登录 | 1 | false / OFFLINE | 离线 |
| 目标切入 B，尚无 A 会话 | 1 | true / ONLINE | 离线 |
| 目标再切入 A | 2 | true / ONLINE | 在线 |

**原因与影响**　[成员筛选](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserApplicationService.java#L181)按当前租户执行，[补充状态](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserApplicationService.java#L254)只传账号 ID，[Auth 批查](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineUserAdapter.java#L191)固定使用 global。A 管理员因而能感知成员在 A 以外的在线活动。现有 [T01、T19 用例](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L1348)比较监控与仪表盘，未比较成员列表。实测未取得其他租户名称或会话内容。

**关闭条件**　由可信的应用上下文确定查询范围，贯穿批查端口、单体适配、内部 HTTP 和 Redis。定义平台、租户和关闭多租户三种口径。用同一账号覆盖未登录、只在 B、两边在线、仅退出 A、退出全部，两个列表的布尔值和状态文本须与各自租户监控一致。批查失败不得用全局结果补齐，平台授权视图继续按约定统计。三规格都跑。

<a id="u02"></a>
### U02　多副本单体可以沿用单机文件配置

**实测**　将 [签收值生成函数](../../deploy/release/admission.py#L251)输出叠加到通用 Chart，仅补齐单体名称。Lite 和 HA 的拓扑下限分别为 1/1 和 2/2，两份真实渲染结果均启用 HPA，范围 2–8。均未注入单体副本声明、共享存储类型或持久卷。再给[运行核对函数](../../deploy/release/admission.py#L146)两台不同 Ready 节点的模拟 Pod，镜像一致，显式声明单副本和 local，两种规格的副本与节点检查均接受。该实验限于模板与核对函数。

**原因与影响**　[单体配置](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml#L150)默认声明 1 副本，[文件存储](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml#L265)默认 local。[生产装配保护](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java#L41)依赖该声明。[模板](../../deploy/helm/eagle-service/templates/deployment.yaml#L2)在单体预算为默认 0 时也跳过数据库乘积检查。按默认池上限，8 副本合计上限可到 160 个连接，未计终止中的实例。文件可能只在一台 Pod 可读，替换后也可能丢失。[手册](../../deploy/release/README.md#L62)已要求正确配置，[HA 冒烟](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MonolithServices.java#L94)显式提供了这些值，无法发现交付缺项。

**关闭条件**　在生成值、模板和运行核对中绑定规格、固定或弹性副本上限、连接预算及存储。Lite 本地模式限定单副本并验证持久挂载。HA 声明与固定副本或 HPA 上限相符，强制共享存储。缺配置、旧单机声明、预算不足、实际生效值偏离均阻断。用两容器交叉上传下载、重建后逐字节核对，调高 HPA 后重算预算。现场物理双机仍另签。

<a id="u03"></a>
### U03　文件恢复告警已迁移，正式冒烟仍等待旧日志

**实测**　[正式三服务用例](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java#L436)完成 8 次失败、202 到 409、错误码 40010 及无 Retry-After 检查，随后第 436 行等待 15 秒超时。全文检索只有这条测试仍引用“文件恢复需要人工处理”。`039880e9` 移除了这条日志，当前由[定时采样](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileRecoveryMetrics.java#L32)及 [Prometheus 规则](../../eagle-services/observability/prometheus/alerts.yml#L21)处理。该失败使后续工单、下载和清理断言未执行。[候选清单](../../deploy/release/candidate.py#L23)要求这 16 项全部通过。

**独立对照**　保留仓库原用例，在临时目录复用同一业务步骤，把等待条件指向当前 Prometheus 耗尽指标，并在工单完成后检查归零。第 8 次失败后指标为 1，旧日志未出现。同一工单两次提交依次返回 true、false，原文下载一致、暂存行数为 0、指标回到 0。该结果定位了断言与现有实现的差异，未覆盖真实告警送达，也不抵扣正式失败。

**关闭条件**　正式用例改为等待成功采样时间更新、耗尽量从 0 到 1、工单首次接受及重复拒绝、原文一致、暂存清零、耗尽量恢复为 0。保留预算和 409 契约，在告警演练中核验触发、采样中断、恢复及接收回执。执行完整 `smokeTest` 和候选报告复算，禁止靠跳过用例或增加旧日志等待时间放行。

## P1 · 版本生产验收前完成

<a id="u04"></a>
### U04　恢复摘要遗漏消息、回执与待投递顺序

**实测**　通过 [recovery.py](../../deploy/verification/recovery.py#L329) 的迁移与演练数据，在 PostgreSQL 16 增加各一条隔离记录、站内信和读位。用 `pg_dump -Fc` 备份 Auth 和 System，再在第二个无网络容器还原。原样摘要一致。每次改变一行，系统库每个反例独立回滚，最后单独变更 Auth。文件大小变化能被识别，以下五项未被识别。

| 变化 | 对账缺口 | 恢复验收必须能证明 |
|---|---|---|
| 缺一行 sys_amqp_quarantine | 未纳入清单 | 隔离原件与解决状态完整 |
| 缺一行 user_message | 未纳入清单 | 原接收人、业务键、已读状态和内容一致 |
| 清空 user_announcement_cursor.read_ids | 未纳入清单 | 用户读位和实际回执一致 |
| 改写 sys_dead_letter.payload | 仅验事件标识和状态 | 可按原目标重放正确内容 |
| 改写 outbox_record.record_key | 未验分区排序键 | 同聚合顺序和待办路由保持 |

**关闭条件**　恢复脚本按租户和稳定主键排序，在受控库内计算含明确字段边界的摘要，敏感原文不出库。保留既有文件反例，五种新差异都必须使恢复签收失败。原样还原后用原账号读消息、比对未读、重放待办并核对副作用唯一。这里验证了对账的检出能力，未观察到备份工具本身丢行。

<a id="u05"></a>
### U05　撤销完成一半会使在线页整体不可用

**实测**　同租户两个不同账号各有一个会话。用生产 [Lua 脚本](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineIndexScripts.java#L101) 建立索引，模拟 [forceLogout](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineUserAdapter.java#L205) 写入撤销标记、尚未完成数据库删除及索引清理的中间状态。租户页和全局页均返回 `session unavailable`，两边计数仍为 2，批查仍含该账号，重建申请返回 0。由此可影响同页正常用户。本实验没有断言被撤销令牌仍能访问。

**关闭条件**　保留撤销优先和持续拒绝语义，为数据库清理及派生索引提供可重入补偿、积压指标和重试上限。实测在每个持久化步骤后中断、恢复、重试，覆盖同一身份仍有另一有效会话。确认已撤销会话不会复活，分页、批查和计数收敛，同页其他身份可见，成功强退后旧令牌立即失效。

<a id="u06"></a>
### U06　旧的全部已读请求能清除新回执

**实测**　真实[查询服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L82)搭配可控快照与仓储。请求甲先取到仅含 1 的快照并暂停。请求乙确认 1、2 并完成，未读为 0。甲恢复后才读到最新游标，使用旧快照[保留交集](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/UserAnnouncementCursor.java#L52)，回执变为仅 1，最大时间不变，未读回升为 1。甲读游标时已能看到乙的版本，单靠实体乐观锁不能排除这个顺序。未在真实数据库上压测发生频率。

**关闭条件**　读确认采用合并语义，清理过期或撤回 ID 时使用能证明其失效的新鲜依据。用独立事务控制“甲读快照、乙发布后确认并提交、甲再读游标并提交”，检查最终已读集合、列表及未读数。补测同时首次确认、失去再恢复受众资格、迟到公告和提交回滚。

<a id="u07"></a>
### U07　反查集合的成本随历史登录次数增长

**实测**　同账号分别签入 1 秒和 300 秒的两条合成会话。短会话自然过期后，原件只剩 1 条，租户在线人数为 1，账号反查集合仍有 2 个成员，集合剩余 298 秒。[更新脚本](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineIndexScripts.java#L46)延长整个集合寿命，仅显式退出才移除成员。[账号撤销处理](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/AccountSecurityEventHandler.java#L45)遍历全量结果，缺少原件仍可能使用默认 3,600 秒撤销标记并逐条执行数据库删除。持续续期下没有按成员自然淘汰的保证。未据此认定 5 秒目标已超时。

**关闭条件**　按会话截止时间维护有界反查，兼容旧集合并分批淘汰。以长期滚动登录和短会话自然过期压测，核对有效数、反查规模、Redis 命令和 SQL 次数。与 U05 联测注销、禁用、重试和跨节点失效，确认所有有效会话均被处理，5 秒内生效，其他租户读写达标。

<a id="u08"></a>
### U08　索引就绪标记不能证明新旧写入已经收敛

**实测**　先完成一次建索引，再按旧格式写入仅有原件、TTL 为 300 秒的会话。原件存在，[重建入口](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/adapter/OnlineIndexScripts.java#L11)返回 0，新租户计数为 0，分页结果为空。另一次仅移除租户有序集，原件仍在，也返回同样结果。[运行手册](../../eagle-services/eagle-auth-service/README.md#L196)已有独占窗口人工重建要求。[旧版读写验收](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ReliabilityProbe.java#L206)只验证角色读写，无法证明旧版会话被接管。未实际运行旧镜像，局部丢键为故障注入。

**关闭条件**　把旧写入端退出、回填、原件与索引抽样对账纳入回退再升级的签收步骤。遇到异常缺键时能识别未知状态、告警并限速修复，避免每次请求扫描全平台。实跑旧版新增会话、回到新版、并行新登录和退出、重建中断及重试，确认各范围人数、分页、有效期一致，已撤销会话不得重新入列。

<a id="u09"></a>
### U09　可用性清单可以重复计入同一副本

**实测**　[探针](../../eagle-services/observability/prometheus/availability.py#L41)按组内小写网络地址字符串去重。模拟所有目标成功，HA 将同一 HTTP 主机省略端口和显式 80 两种写法计为 2/2。三服务复用相同两个管理地址，Gateway、Auth、System 各自也显示 2/2。[就绪告警](../../eagle-services/observability/prometheus/availability.rules.yml#L11)据此无法识别漏监控。实验使用模拟响应，未向外部地址发请求。

**关闭条件**　规范化协议、主机和有效端口，在整份安装清单检查目标唯一性，并与实际部署及抓取目标按服务和实例标识比对。误配、缺失和跨组复用必须显式报错。对正确清单再执行单实例失联、零就绪、入口异常和恢复通知，核对各组独立结果。主机独立性仍由现场证明。

## P2 · 随迭代处理

<a id="u10"></a>
### U10　同一个业务键换了收件人仍被当作正常重投

**实测**　[消费端](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/infrastructure/messaging/SendUserMessageConsumer.java#L73)优先使用业务键，缺失时取稳定事件标识。[应用服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/application/service/SendMessageApplicationService.java#L42)只判断键是否存在。在同租户模拟仓储中先向用户甲发送，再同内容重投，再改收件人及正文并沿用原键。两次都返回 null，最终只有首条记录。当前唯一性符合已约定的租户级业务键，风险在于上游键复用错误难以识别。

**关闭条件**　明确一个业务键对应的不可变意图，至少含接收人和业务类型，明确正文变更策略。合法重投仍只有一条消息和一次推送，冲突应可追踪、可隔离，不打印原文。保留显式业务键与相同事件回退键的兼容性。批量发信接入前验证逐收件人键和并发重投。

<a id="u11"></a>
### U11　路由清单检查了注解文本，未确认生产装配

**实测**　原仓与最近的换名导出工程均先通过 [verify_routes](../../deploy/verification/catalog.py#L21)。在内存中分别把建档消费者、死信监听器的组件注解变为注释，或仅在 local 配置下启用。每个工程四个变体均被清单接受。当前实际建档通道已通过 T18 的正向场景，反例说明静态清单不能独立保障生产 Bean 存在，不推断整套 CI 都会漏掉这些变化。

**关闭条件**　保留静态清单，在生产条件下用最小应用上下文核对消息类型、交换机、路由键、消费组和死信监听器实际装配。原仓与换名工程均应拒绝这四个变体。同步 [AMQP 开发指引](../../.agents/skills/eagle-cloud/references/amqp.md)，生成新通道时配套装配反例。

<a id="u12"></a>
### U12　签收复算只核对缓存目标值

**实测**　[运行探针](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ReliabilityProbe.java#L93)在 Java 中检查并打印目标 TTL 和实测剩余秒数。[采集器](../../deploy/verification/evidence.py#L63)仅核对五个目标值的集合，[候选校验](../../deploy/release/candidate.py#L173)未复核剩余值。在合成候选中省略全部剩余时间，或将其全设为 9,999 秒，归档、发布数据校验和离线报告复算都接受，包括目标 10 秒的行。T17 的字节摘要校验仍有效，实测未改动已签收包。

**关闭条件**　每个区域记录稳定名称、目标、剩余时间、预热耗时及容差，独立按区域复算上下界。缺字段、超界、区域重复、同 TTL 两区域互换错报都应失败。正常三规格和脱敏下载件均能复核。若当前上线依赖独立复算缓存指标，提为签收前置。

## 验收顺序与交付边界

1. **P0 已通过本机验收。** 三规格成员视图、单体交叉读写与重建、完整三服务冒烟及报告复算结果见[整改记录](verification/2026-12-22-U01-U03.md)。首次失败保留在原评审与复跑说明中。
2. **P1 已通过本机验收。** 恢复对账与公告回执、会话撤销与新旧索引交接、逐实例监控及告警送达见[整改记录](verification/2026-12-22-U04-U09.md)。现场回退再升级仍需记录旧写入端退出及真实部署清单。
3. **P2 已通过本机验收。** 消息冲突、生产路由装配及缓存证据复算见[整改记录](verification/2026-12-22-U10-U12.md)。正式发布前需补齐现场证据。用同一候选重跑适用 A01–A15，按规格保留正式镜像摘要、恢复点、容量、告警送达和回退结果。此前 [R06、R07 长稳实测](verification/2026-12-21-R06-R07.md)仅代表当时基线。
4. **保持外部项独立。** R05、R06 继续等待独占且获准停机的双机和独立入口。按[现场演练手册](../../deploy/verification/host-drill.md)核对应用主机退出后 5 分钟内稳定恢复、已确认核心写入零丢失、剩余主机读写分位和连接预算。本机证据不抵扣现场验收。
