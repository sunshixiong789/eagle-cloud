# Eagle Cloud 整改后二次复评

**二次复评进度**　[S01–S03 三项 P0](verification/2026-12-21-S01-S03.md)、[S04–S09 六项 P1](verification/2026-12-21-S04-S09.md)、[S10–S16 七项 P2](verification/2026-12-21-S10-S16.md)均已通过本机验收。[P0 实测](verification/2026-12-21-S01-S03.json) · [P1 实测](verification/2026-12-21-S04-S09.json) · [P2 实测](verification/2026-12-21-S10-S16.json)。下文复评数量为整改前基线。R05、R06 物理双机另列待验，尚未批准生产切流。

2026-12-21 · 基线 `14a5678b` · [本轮实测数据](verification/2026-12-21-review.json) · [上一轮 17 维复评](Eagle-Cloud-整改后复评.md) · [生产验收标准](Eagle-Cloud-生产验收标准.md)

**建议保留双部署模式，暂缓 2.0.0 生产签收。** 本轮登记 **16 项待整改或补验事项，P0 有 3 项、P1 有 6 项、P2 有 7 项**。最高风险集中在上传拒绝后仍能发布、业务黑名单缓存与权威数据不一致、Kubernetes 在预期版本和就绪状态未收敛时仍可通过上线检查。三项分别有本机实测、代码与单测、离线模拟支持，证据强度不同。

评审沿用长期运营的统一 SaaS、共享库共享表、租户同等级服务。安装时选定单体或三服务，两个模式采用相同业务承诺。精简单体、高可用单体与三服务分别举证。按 [ADR-0001 Q58](../adr/0001-platform-positioning.md#q58-按风险排优先级)排序，先看不可接受的业务结果和失去控制的发布，再看影响范围、恢复手段和触发条件。优先级为本轮建议。每个 S 编号只计一次，不与历史任务相加。

## 风险排序与处理顺序

| 顺序 | 级别 | 要关闭的问题 | 本轮依据 | 适用范围 |
|---|---|---|---|---|
| [S01](#s01) | P0 | 上传返回 403，租户恢复后文件却可见 | 实测 | 共用文件链路 |
| [S02](#s02) | P0 | 业务黑名单缓存读取失败或漏写时，已生效规则可能被判为不存在 | 代码、已有单测 | Auth，两种模式 |
| [S03](#s03) | P0 | 切流前检查未确认 Deployment 目标版本、控制器进度和 Pod 整体就绪 | 离线模拟 | Kubernetes 上线路径 |
| [S04](#s04) | P1 | 预约公告提前推送，到时漏显，尚未看到也可能被标为已读 | 实测 | 公告、实时推送 |
| [S05](#s05) | P1 | 成员改角占满连接池后再申请连接，稳定出现 500 | 两次受控复现 | 两种模式共用成员服务 |
| [S06](#s06) | P1 | 标签推广没有核实全部必过检查来自同一提交 | 工作流对照 | 全部正式标签 |
| [S07](#s07) | P1 | 完成事件移入归档后，原检索与重放工具无法继续处理 | 实测 | 开启 completed 归档前 |
| [S08](#s08) | P1 | 同一租户并发创建返回 500，顺序重试返回 409 | 两次受控复现 | 核心租户 API |
| [S09](#s09) | P1 | 全组未就绪时，服务失联告警可能保持正常 | 规则对照 | 三种规格 |
| [S10](#s10) | P2 | 管理员建号成功但真实姓名没有进入档案 | 两次实测 | 账号与用户档案 |
| [S11](#s11) | P2 | 无有效受众的定向公告仍返回成功 | 实测、代码 | 角色及标签定向 |
| [S12](#s12) | P2 | 永久关闭租户的暂存文件持续进入恢复扫描 | 代码 | 启用租户关闭的安装 |
| [S13](#s13) | P2 | 文件恢复耗尽通知发送失败后不再补送 | 代码、默认配置 | Webhook 告警 |
| [S14](#s14) | P2 | 新生成服务的生产注册 ID 仍随机，开发指引遗漏单体入口 | 模板、历史复现 | 新服务和生成项目 |
| [S15](#s15) | P2 | 查询一页用户或统计数仍需加载整租户成员 ID | 查询链路 | 大租户放量前 |
| [S16](#s16) | P2 | 上版证据过期后，标签流水线缺可信恢复入口 | 工作流对照 | 低频发布、首次接入 |

**复评时的推进顺序**　先关闭 S01–S03，在修复前暂停受影响路径的签收。随后业务组复验 S04、S05、S08，交付组并行关闭 S06、S09。S07 在未通过前保持默认暂停。版本收口时复跑适用的 A01–A15，使用同提交、同候选的证据。P2 若成为本次交付的必要条件，按 Q58 提级。原 [9 项 P3](verification/2026-12-17-P3.md)沿用触发条件，当前没有要求扩展存储隔离、增加部署模式或拆分服务的新依据。

## 上轮结论与本轮边界

- [R01–R04](verification/2026-12-17-reassessment-P0.md) 的冻结前置校验、脱敏、坏消息隔离和候选验证仍有原范围证据。S01 新测的是**暂存提交之后**的冻结。S03 在已批准清单之后验证部署状态。两项均补充原验收边界。
- **R05、R06 的物理双机验收按决定保留待验。** 不计入 16 项。本轮没有连接远端环境或退出真实主机。R05 仍需在独占双机和独立入口下分别退出 A、B，核对恢复不超过 300 秒、已确认核心写入零丢失。R06 仍需核对现场副本、滚动峰值、后台与运维连接预算及单机承载。[双机手册](../../deploy/verification/host-drill.md)
- [三规格本机演练](verification/2026-12-20-R05-R07.md)和[高可用单体两轮复验](verification/2026-12-21-R06-R07.md)继续有效。R07 按每秒 1、2、4 对普通读写及每秒 2 对持续 15 分钟并叠加热租户的示例计划通过。S05 是额外的事务交错场景，不能据此解释 12 月 20 日的 3203 ms 慢写。
- [R08–R16](verification/2026-12-17-reassessment-P1.md) 和 [R17–R19](verification/2026-12-17-reassessment-P2.md) 保留原本机验收结果。R15 真实发现、R16 外部入口随安装签收。R17 到期过滤与本轮 S04 生效前后是两个方向。R18 的分级目标差距在文末单列。

## 17 个维度逐项核对

每行保留已证明的能力，并给出该维度应验证的结果。场景编号对应[共用验收表](Eagle-Cloud-生产验收标准.md#2-共用验收场景)。实施时沿用既有模块职责，共用场景分别在适用规格执行。

| 原维度 | 本轮核对及可保留的设计 | 需要补齐的验收 |
|---|---|---|
| 01 底座定位与设计原则 | [双模式 ADR](../adr/0002-dual-deployment.md)与现有三规格符合按规模选型、安装后固定拓扑的定位 | 以一个普通租户在其他租户密集改角期间仍能读写作为共同承诺。按规格给出就绪副本和恢复曲线，不能将一种规格的结果转给另一种。A11、A14，[S05](#s05)、[S09](#s09) |
| 02 技术栈与工程化 | [构建入口](../../settings.gradle)与 Java 25、Gradle 9.9.2 离线构建、静态检查、19 个测试模块相符。没有本轮必须更换技术栈的证据 | 对标签重查 CI 专项检查，生成服务也要验收生产配置和升级。A01、A15，[S06](#s06)、[S14](#s14) |
| 03 模块划分与架构边界 | [System 九模块](../../eagle-services/docs/service-modules.md#L20)通过 Modulith 测试。成员查询和角色校验已有公开契约 | 查询端口应限制结果规模，写协作要明确事务归属。验证页大小固定时不再搬运全部成员，且不跨模块读取内部实体。A02、A11，[S05](#s05)、[S15](#s15) |
| 04 轻量 DDD 与领域建模 | [租户状态](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/Tenant.java#L270)和[公告时间区间](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/Announcement.java#L66)已有领域判定 | 对暂存、发布、拒绝、永久关闭逐个验证合法转换。公告保存和生效分开验证，覆盖撤回与到期。A06、A08，[S01](#s01)、[S04](#s04)、[S12](#s12) |
| 05 六边形架构与依赖装配 | [角色校验适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantRoleValidationAdapter.java#L44)与[租户可写查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantAvailabilityQueryImpl.java#L24)已隔离具体实现 | 验证相同租户、切换租户时实际占用的物理连接数，确保端口能分辨暂时不可写和永久关闭。A08、A11，[S05](#s05)、[S12](#s12) |
| 06 数据访问与事务管理 | [创建租户](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantApplicationService.java#L82)有事务与唯一约束，改角通过行锁保护 Owner | 在事务提交和等待边界检验唯一冲突映射、连接耗尽、回滚后角色完整性，避免只测顺序路径。A02、A11，[S05](#s05)、[S08](#s08) |
| 07 模块间通信与业务编排 | [账号事件接收](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L83)和[文件发布](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L159)分离了模块职责与外部 I/O | 从外部请求回查最终档案、文件和任务，核对可选字段及 HTTP 回执。A03、A08、A15，[S01](#s01)、[S10](#s10) |
| 08 事件驱动与异步任务 | [隔离和重放](../../deploy/operations/README.md#L23)已有工单和去重。[广播监听](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/realtime/infrastructure/websocket/MessageRealtimePushListener.java#L82)在提交后运行 | 让事件跨过业务生效时间、归档日和实例重启。确认未到时不发、已归档可按授权恢复、重复消费只生效一次。A06、A09、A10，[S04](#s04)、[S07](#s07) |
| 09 API 设计与异常处理 | [接口演进约定](../adr/0009-api-evolution.md#L21)覆盖幂等、冲突与旧调用方。文件控制器已能返回 202 | 客户端能据 201、202、403、409 决定是否重试。拒绝无受众的请求，任何成功字段都能在最终结果中核对。A02、A08、A15，[S01](#s01)、[S08](#s08)、[S10](#s10)、[S11](#s11) |
| 10 认证、授权与多租户 | [切租、撤权和订阅隔离](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L73)已有回归，业务黑名单与令牌撤销分别处理 | 按权威数据核对名单读失败和同步延迟，停用与活跃请求交错时核对每个承诺结果。A04、A05、A07，[S01](#s01)、[S02](#s02) |
| 11 通用业务模块 | [上传恢复契约](../../eagle-services/docs/oss-minio.md#L22)、消息、用户和运营统计已有可用入口 | 以实际调用方的文件 ID、收到正文的时刻、列表可见性、未读数和档案字段联合验收。A03、A06、A08，[S01](#s01)、[S04](#s04)、[S10](#s10)、[S11](#s11) |
| 12 缓存与基础设施 | [缓存与资源预算 ADR](../adr/0008-cache-infrastructure.md)明确缓存时序、嵌套连接与重试责任 | 同时验证负缓存和时间推进，压满外层连接后观察内层等待。记录失败、补偿、修复后回源量和对照租户延迟。A06、A07、A11，[S02](#s02)、[S04](#s04)、[S05](#s05) |
| 13 日志、监控与可观测性 | [既有规则](../../eagle-services/observability/prometheus/alerts.yml)覆盖失联、5xx、延迟、连接等待等，R02 已验证部分日志脱敏 | 在管理端点仍可抓取及告警通道短暂失败时验证告警送达、持续状态和恢复通知。A12、A13，[S09](#s09)、[S13](#s13) |
| 14 测试与架构约束 | [分级覆盖率检查](../../deploy/verification/coverage_tiers.py#L53)、ArchUnit、Modulith 和默认测试通过 | 将本轮负例放入对应层级。默认单测用 Fake 和可控时钟，真实锁、跨实例、消息和存储只在显式集成任务执行。A02、A06–A11，[S01](#s01)–[S08](#s08) |
| 15 部署与持续集成 | [候选脚本](../../deploy/release/candidate.py)校验镜像、冒烟、回退、恢复等。部署层可拒绝运行镜像混装 | 将同提交检查、候选、审批、期望模板与实际就绪副本串联。用过期上版和滚动未结束的反例阻断推广或切流。A01、A14，[S03](#s03)、[S06](#s06)、[S16](#s16) |
| 16 AI 辅助开发与代码生成 | [接入指南](../../.agents/skills/eagle-cloud/references/getting-started.md#L165)提供单体装配路径，构建逻辑测试通过 | 将根项目地图与真实构建入口对齐，最小、完整模板验证非正常重启和多副本注册，避免新项目重引旧问题。A15，[S14](#s14) |
| 17 架构收敛与实施路线图 | [ADR 索引](../adr/README.md)、[验收标准](Eagle-Cloud-生产验收标准.md#5-发布签收)、历史报告已可追溯 | 将 S 项关联原 A 场景，逐项登记提交、规格、制品摘要、反例和复验结果。发布签收分开记录整改通过、条件未开启和现场待验。[S03](#s03)、[S06](#s06)、[S07](#s07)、R05/R06 |

## P0 · 受影响路径在修复前不应签收

<a id="s01"></a>
### S01　文件暂存与拒绝回执不一致

**System 文件、租户和 API，A04、A08。** [上传服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/service/FileApplicationService.java#L126)先提交暂存，再写对象，最后调用[发布事务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java#L100)复核可写性。此时停用导致 [ForbiddenException](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/Tenant.java#L280)，不属于暂存分支捕获的异常。[控制器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/interfaces/controller/FileController.java#L68)只有拿到 pending 回执才返回 202 和文件 ID。[既有恢复测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/file/infrastructure/storage/FileUploadRecoveryTest.java#L80)验证了暂存能够恢复，缺少第一次 HTTP 结果。

- **实测**　在一次性数据库暂存插入后暂停该事务，让停用请求排在同一租户行锁上，再放行。无幂等键的上传返回 403，停用返回 204，暂存 1、可见 0。启用返回 204，仅把重试时间提前，后台恢复后暂存 0、可见 1。没有在停用期间发布，也没有第二次上传。误报拒绝会使无键客户端重传，产生重复文件或配额占用的风险。
- **整改及关闭**　按[对外契约](../../eagle-services/docs/oss-minio.md#L22)明确受理点。已受理且仍会恢复的任务返回 202、同一 ID、查询位置和重试间隔，冻结期间不可读。明确拒绝的 403 不得留下可发布任务。覆盖暂存前已停用、暂存后停用、恢复和关闭，同键重试与无键请求分别核对文件数、内容、可见性、配额及审计，保持发布前复核。

<a id="s02"></a>
### S02　业务黑名单的缓存故障被当成确定未命中

**Auth 与缓存，A04、A05、A07。** [存储适配器](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/cache/RedisBlacklistCacheStore.java#L45)读异常时记录将回源，实际返回 false。[应用服务](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/service/BlacklistApplicationService.java#L107)遇 false 直接结束，只有命中才核实数据库。[提交后异步更新](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/BlacklistCacheSyncHandler.java#L42)失败或乱序也可能留下负结果。[业务校验](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/support/BlacklistChecker.java#L28)依赖这一结论。此处只评估已生效规则的执行一致性，不外推到令牌撤销链路。

- **证据**　[适配器异常测试](../../eagle-services/eagle-auth-service/src/test/java/com/eagle/auth/core/infrastructure/cache/RedisBlacklistCacheStoreTest.java#L108)期望 false，[服务未命中测试](../../eagle-services/eagle-auth-service/src/test/java/com/eagle/auth/core/application/service/BlacklistApplicationServiceTest.java#L117)要求不查库。这两组测试本轮均通过。尚未测量生产命中比例、故障期间其他依赖的表现或真实请求影响。
- **整改及关闭**　区分不可判定与权威否定。未能证明缓存完整时按权威规则判断，权威数据也不可读时给出明确不可用结果。补偿漏写、乱序和重启预热，日志与实际处置一致。以 Fake 注入已生效、移除、到期、读失败、漏写和乱序，验证两种模式及多副本返回一致，恢复后无陈旧规则，回源压力受控。只处理读异常仍会遗漏写失败。

<a id="s03"></a>
### S03　Kubernetes 切流检查只看当前应用容器

**交付与平台，A14。** [操作手册](../../deploy/helm/README.md#L25)依赖切流前核验。[入口](../../deploy/release/admission.py#L95)只从 Deployment 取选择器和期望副本数，[副本检查](../../deploy/release/admission.py#L56)核对指定容器声明、运行摘要、容器 ready 和删除标志。未检查模板的目标版本、控制器是否已处理最新变更，以及 Pod 整体是否就绪。当前副本仍是获批镜像时，后续滚动可能将其替换。

- **离线模拟**　固定上游审批为有效，以三服务各两个副本模拟 kubectl 返回。仅改变 System，分别让模板镜像变化、`generation=12` 且 `observedGeneration=11`、应用容器 ready 但 Pod Ready 为 False，三个异常样例均放行。正常样例放行，运行摘要不符的样例被拒绝。未操作真实集群，未测试签收包生成。
- **整改及关闭**　校验模板与批准引用、目标代次、新旧副本收敛、就绪及可用数量、Pod 归属和 Ready 条件，保留运行摘要比对。新增这三组反例、滚动中途、缺失状态与正确收敛样例。隔离集群中实测变更尚未生效时拒绝切流，全部稳定后再放行，回退执行同样核验。

## P1 · 版本内生产验收前完成

<a id="s04"></a>
### S04　预约公告的广播、缓存与已读游标不同步

**消息、实时推送，A06、A10。** [发布用例](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementAdminApplicationService.java#L37)接受未来时刻 T，[保存事件](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/Announcement.java#L108)在插入时产生，[监听器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/realtime/infrastructure/websocket/MessageRealtimePushListener.java#L82)提交后立即广播 ALL 的标题和正文。[查询](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/repository/AnnouncementRepository.java#L22)只取已生效公告，[快照](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L79)可缓存空集 60 秒。[全部已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L83)在空集时把游标推到当前时刻。

- **实测**　同租户用户先订阅，再发布约 9 秒后生效的全员公告。约 2 秒时 WebSocket 已收到正文，列表为空。约 11.3 秒时数据库有效记录 1，列表仍无此项。此时全部已读返回 200。其他公告发布使缓存失效后，该公告出现在列表中，未读数为 0。
- **整改及关闭**　生效时按最新状态复核撤回、过期和受众，再失效缓存并按事件去重推送。限制快照有效期不越过下一次生效边界，游标不得越过漏显记录。暂不支持预约时应显式拒绝。以可控时钟验证 T 前预热、T 时、T 后、短于缓存寿命、撤回和到期，双副本重启后无提前正文、漏显、误读或重复业务通知。

<a id="s05"></a>
### S05　成员角色变更持有外层连接，再借连接时可能互相等待

**租户、用户角色、数据库，A02、A11。** [角色变更](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L86)先锁租户，再经[适配器](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantRoleValidationAdapter.java#L44)对非空角色集合开启 `REQUIRES_NEW`。同一租户也走该路径。[每租户并发 12](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/base/infrastructure/config/TenantTrafficLimits.java#L14)，[单体池默认 20](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml#L73)，[生产取连接超时 5 秒](../../eagle-services/eagle-monolith-service/src/main/resources/application-prod.yml#L8)，[System 池](../../eagle-services/eagle-system-service/src/main/resources/application.yml#L127)同为 20。[原嵌套测试](../../eagle-services/eagle-smoke-test/src/failureSmokeTest/java/com/eagle/smoke/DependencyBudgetSmokeTest.java#L99)最多 10 个外层事务，[容量探针](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/LocalCapacityProbe.java#L142)普通写以角色创建为主。两者都不能证明 20 个外层持连时仍可进入内层。

| 隔离单体，两轮从空库开始 | 外层等待数 | 释放锁约 275 ms 后 | 两轮各自 HTTP 结果 | 释放锁至批次收齐 |
|---|---:|---|---|---|
| 两租户各 4 个改角 | 8 | 锁等待 0，事务内空闲 0 | 8 次 200 | 两轮均在首次采样后收齐 |
| 两租户各 10 个改角 | 20 | 锁等待 18，事务内空闲 2 | 18 次 200，2 次 500 | 5249、5247 ms |

- **方法与限制**　建立两个租户，各含同一合成账号及本租户角色。单发非空角色 PUT 均成功。在独立测试连接中对这两行持有更新锁，等原路 HTTP 请求到达行锁再提交释放。两轮均出现连接池超时日志，恢复后单发 200。观测符合两个队首事务等待新连接、其余持连接等锁的链路。表中时长含采样间隔，为批次时长。没有测量自然出现概率、第三租户损失或三服务故障率。
- **整改及关闭**　同租户、同上下文优先复用事务。需切租时保留隔离并在借外层连接前限制并发，为内层与其他业务预留容量。复跑原 2×4、2×10，增加第三租户普通读写、不同角色集和并发删除。在预算内完成全部操作，无池超时、悬挂角色和跨租户串读。超预算明确快速拒绝。对照租户查询 P95/P99 ≤ 300/800 ms，写入 ≤ 500/1500 ms，报告连接峰值和等待。保留原 R06、R07 门槛。

<a id="s06"></a>
### S06　正式标签与同一提交的专项门禁缺少绑定

**CI 与发布，A01、A15。** [ADR-0012](../adr/0012-deployment-release.md#L21)要求发布覆盖全部门禁。[CI](../../.github/workflows/ci.yml#L71)单独执行分级覆盖率、Redis 兼容、事件清单与验收脚本测试。[发布工作流](../../.github/workflows/release.yml#L44)运行规则、发布测试、模板和 Gradle 检查，[标签任务](../../.github/workflows/release.yml#L131)随后调用[候选验证](../../deploy/release/candidate.py)。后者确有故障冒烟、镜像和回退检查。仓内流程没有证明上述其余专项在同 SHA 上成功。外部受保护规则未核验，未尝试真实推广。

**关闭**　将必过项复用为共同作业或校验可信同 SHA 成功记录。涉及制品的验收另外核对候选摘要。缺项、失败、取消、其他提交通过、错误制品均不得进入推广，完整同批次正例才放行。把检查名称、提交、证据摘要与结果写入可留存报告。

<a id="s07"></a>
### S07　归档后无法沿用源事件检索和重放

**Auth、System、运维，A09、A14。** [操作约定](../../deploy/operations/README.md#L42)默认暂停归档。微服务的源端 COMPLETED 不能证明消费已完成。[归档函数](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612180003__retention_batches.sql#L74)按状态、日期和人工保留搬移记录。[运维视图](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612170001__operational_evidence.sql#L57)与[重放函数](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/auth/V202612160002__account_event_replay.sql#L25)仅查询活动表。

**实测及关闭**　在单体测试库选已完成注册事件，先确认重放返回 true，回滚到保存点。仅在同一测试事务启用该策略、把完成时间回拨 8 天。移动 1 条、快照仍有 1 条，原视图返回 0 条，同记录同事件、新操作号重放返回 false。整个测试事务已回滚。没有模拟远端消费失败，也未发现原始快照丢失。保持策略暂停，直到能自动保留未结案件或从归档受控恢复。跨 7 天构造源端已完成、消费端死信未结案场景，核对检索、授权、工单、原事件身份、重复重放唯一效果及再次归档不冲突。

<a id="s08"></a>
### S08　相同租户并发创建的冲突语义不稳定

**租户 API，A02、A15。** [先查重再创建](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantApplicationService.java#L89)与[数据库唯一约束](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V202612080002__add_tenant_module_and_role_isolation.sql#L19)之间仍有并发窗口。两轮测试均以 PostgreSQL SHARE 表锁让两个相同租户 ID 的请求完成查重、等待插入，确认两个请求阻塞后释放。每轮各返回 201 和 500，表中仅 1 行，随后同请求 409。唯一性有效，调用方无法按同一冲突契约处理首次并发失败。

**关闭**　在完整事务边界识别已知租户 ID 和域名约束，映射到各自稳定业务码，保留未知数据库异常。对相同 ID、相同域名、同键异参、响应丢失与角色初始化失败分别复跑。非首个请求应得到约定重放结果或 409，核对租户、初始角色和 Owner 无半成品或重复副作用，验证错误码与请求 ID。

<a id="s09"></a>
### S09　抓取成功不能证明整个服务组仍可接流

**可观测性、运维，A11–A13。** [Prometheus](../../eagle-services/observability/prometheus/prometheus.yml#L16)抓取管理端口，[失联规则](../../eagle-services/observability/prometheus/alerts.yml#L4)依赖 `up == 0`，5xx 与延迟依赖请求样本。[依赖故障探针](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ReliabilityProbe.java#L320)覆盖 readiness 503、liveness 200，[告警演练](../../deploy/verification/telemetry.py#L95)覆盖停进程和延迟。当前未见覆盖整组被摘流但管理指标仍可采、目标全部消失的规则。现场是否有外部探针未核实。

**关闭**　按部署规格以期望与可服务副本数、独立业务入口探测和目标缺失判断可用性。保持管理口可采且没有业务流量，演练高可用规格 2→1→0→2、精简 1→0→1，另测抓取目标消失。记录首次告警时间、等级、去重、恢复通知与不可用区间。外部监控已有等效规则时提供同批实测证据。

## P2 · 随平台迭代，进入交付范围时提级

<a id="s10"></a>
### S10　管理员创建账号丢弃真实姓名

**账号、档案，A03、A15。** [请求](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/interfaces/dto/request/CreateAccountRequest.java#L40)声明真实姓名，[控制器](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/interfaces/controller/AccountController.java#L62)传入 name，[应用服务](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/application/service/AccountApplicationService.java#L81)构建 ProfileHints 时未使用该值。[注册事件](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/domain/event/AccountRegisteredEvent.java#L21)和[用户建档](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L83)也没有携带它。两轮使用合成姓名和昵称建号均返回 201，用户行和昵称均存在，name 为 NULL。

**关闭**　确定真实姓名的归属和允许传递的边界。支持该字段时通过受控、兼容旧版本的路径写入档案，避免向无关订阅方扩大个人资料分发。若不支持，明确弃用和替代接口，不能静默接受。覆盖只填姓名、姓名昵称均填、旧请求、重复事件，以及晚到事件不得覆盖用户已修改的资料。

<a id="s11"></a>
### S11　定向公告接受不可匹配的条件

**消息，A04、A06。** [请求](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/interfaces/dto/PublishAnnouncementRequest.java#L19)允许空筛选，[匹配逻辑](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/domain/model/TargetFilter.java#L47)对空集合返回 false，[真实用户上下文](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/interfaces/controller/CurrentUserContext.java#L34)尚不提供标签。未传过滤器的 ROLE、TAG 发布请求均返回 200 和 ID，测试用户未看见。代码表明空筛选不能匹配任何用户，标签条件还缺真实来源。

**关闭**　拒绝缺失、空白、空集合等无效角色条件。标签能力接通前明确拒绝 TAG，避免为此额外建设标签平台。经真实入口核对非法请求 4xx 且不落库，有效角色可见、非目标不可见，定向内容不进入全员推送。与 S04 共同验证定向预约。

<a id="s12"></a>
### S12　永久关闭租户的文件任务无法退出扫描

**文件与租户生命周期，A08、A10。** [租户终态](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/Tenant.java#L296)不能再恢复，[可写端口实现](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantAvailabilityQueryImpl.java#L29)只返回布尔值。[认领逻辑](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java#L82)不可写时延后 5 分钟，[暂停](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/domain/model/PendingFileUpload.java#L44)不增加次数，因此未耗尽的暂存行仍满足[后续扫描条件](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/domain/repository/PendingFileUploadRepository.java#L32)。风险是持续扫描和载荷留存。本轮未等待完整关闭周期。

**关闭**　明确可恢复停用与永久关闭。前者恢复后发布一次，后者转入可审计的保留或人工处置状态并退出定时认领，不自动销毁载荷。用时钟推进覆盖申请关闭、撤销、正式关闭、多轮调度和服务重启，核对任务数、对象、配额、台账与其他租户进度。

<a id="s13"></a>
### S13　文件恢复告警首次投递失败后缺少补送

**文件与告警，A08、A12。** [耗尽检测](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileUploadRecovery.java#L46)调用 send 后记录本地已通知状态。相同状态的下一轮直接退出。[Webhook 实现](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/alert/WebhookAlertService.java#L47)对超时、非 2xx 记录日志并返回，调用方无法区分是否送达。恢复事件使用 INFO，低于[默认 ERROR 阈值](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/alert/AlertWebhookProperties.java#L33)。存在日志不代表值班方收到了通知。

**关闭**　暴露持久积压量与最老年龄，区分状态变化与通知送达，给通知配置独立的重试、去重和恢复策略。用本地接收器模拟首次 503、超时、恢复 2xx、连续积压、双副本重启和清空。核对一次有效告警、一次恢复，文件恢复逻辑不等待通知通道，通知无文件内容和凭据。

<a id="s14"></a>
### S14　生成服务与现行生产配置、项目指引分叉

**构建逻辑与开发体验，A15。** [生成器基础配置](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L419)使用随机实例 ID，[生产差异](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java#L629)只覆盖部分发现属性。[现有 System](../../eagle-services/eagle-system-service/src/main/resources/application-prod.yml#L19)已改为服务、地址和端口组合。[历史记录](verification/2026-12-17-reassessment-P0.md#L32)曾见两个实际副本对应三条健康注册。本轮发现模板仍保留触发条件，未实测新生成服务重启。另有[根项目地图](../../AGENTS.md#L10)未列 [settings.gradle 中的单体入口](../../settings.gradle#L28)，开发者容易漏验单体。

**关闭**　同步生产身份策略、生成测试、根规则与迁移说明。在干净项目中生成最小及完整服务，同址异常重启、扩为两副本、摘除一个后分别只有 1、2、1 个唯一可达端点。核对接入文档能独立完成单体装配与三服务接入，重跑构建逻辑、服务、模块和整仓模板验收。既有三服务的修复无需回退。

<a id="s15"></a>
### S15　分页和统计的成本随整租户成员数增长

**用户、角色与运营，A11。** [查询端口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipQueryImpl.java#L55)将[全部活跃账号 ID](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/repository/TenantMemberRepository.java#L126)转为集合，再由[用户分页](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserApplicationService.java#L169)、[角色成员](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/RoleApplicationService.java#L117)和[统计](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/UserRoleStatisticsApplicationService.java#L41)执行 IN 查询。统计还会重复绑定。取一页 20 人也会先传输全部匹配 ID。未测到大租户失败阈值，不据此承诺容量上限。

**关闭**　由公开读契约提供数据库侧分页、筛选和聚合，保持现有模块依赖与页内批量富化。建议在 PostgreSQL 上用千、万、十万成员做阶梯对照，记录执行计划、绑定参数、传输量、堆占用和其他租户延迟。验证空租户、角色过滤、计数、翻页一致，应用侧集合与参数不再随租户总人数线性增长。规模为建议的诊断样本，不替代约定负载。

<a id="s16"></a>
### S16　上版证据超过保留期后缺少自动恢复路径

**发布与运维，A14。** [标签工作流](../../.github/workflows/release.yml#L131)按上版运行号下载唯一清单，[候选证据](../../.github/workflows/release.yml#L155)留存 30 天。[手册](../../deploy/release/README.md#L28)要求失效时使用可信归档，命令行支持 --previous。仓内标签流程未见受控导入分支。若外部没有补充措施，长发布间隔或首次接入可能卡在上版下载。严格拒绝不完整上版应保留，不假定现场没有备份。

**关闭**　记录首个可信基线的建立与审批方式，将正式清单和四个回退镜像纳入持久留存，定义受保护的恢复入口。模拟上版超过 30 天，验证导入的推广状态、受信摘要、版本与真实镜像。缺失、错误、未推广均拒绝，正确清单仍须实跑回退。

## 验证记录与复验方法

**本轮仅做评审。** [脱敏 JSON](verification/2026-12-21-review.json)保留提交、单体 JAR 摘要、测试计数、锁等待、响应分布和业务状态。实测是当前基线的反例。诊断进程正常结束只说明采集完成。没有修改生产行为，以下反例还需要纳入常规回归。

| 本机执行项 | 结果与限制 |
|---|---|
| JDK 25、Gradle 9.9.2，离线构建、静态检查、架构、默认测试、JaCoCo 与 smoke 模块 check | 构建通过，188 个任务中 111 个执行，77 个最新。强制重跑 19 个模块的默认测试，1,581 项通过，失败、错误、跳过均为 0 |
| build-logic 与 scaffold | 强制重跑 16 项通过，失败、错误、跳过均为 0 |
| 验收、发布、Compose | 分别 48、15、2 项测试通过。Compose 生产配置预检、规则及事件清单通过 |
| 分级覆盖率 | 68 个关键文件无门禁异常。相对 [ADR-0011 提升目标](../adr/0011-testing-quality.md#L19)仍有 21 个包未达标，分布为 Starter 5、基础设施 12、应用服务 1、普通领域 1、核心领域 2。沿用 R18 的渐进补齐安排，不重复立项 |
| 额外定向诊断 | 本机精简单体 prod 配置，三次从独立临时库启动。第 1、2 次覆盖 S05、S08、S10，第 2 次加测 S04、S07、S11，第 3 次只测 S01。S03 单独运行离线夹具。其他项为代码、规则、单测或历史记录对照 |

### 复跑现有门禁

```bash
./gradlew --offline --no-build-cache --max-workers=3 --console=plain test --rerun build jacocoTestCoverageVerification :eagle-services:eagle-smoke-test:check
./gradlew --offline --no-build-cache --max-workers=3 --console=plain -p build-logic test --rerun
python3 -B deploy/verification/coverage_tiers.py --check
python3 -B deploy/verification/rules.py
python3 -B deploy/verification/catalog.py
python3 -B deploy/compose/verify.py
python3 -B deploy/compose/test_verify.py
python3 -B -m unittest discover -s deploy/verification
python3 -B -m unittest discover -s deploy/release
```

### 补入反例时的控制变量

- **测试入口**　临时诊断复用 [liteCapacityProbe 类路径](../../eagle-services/eagle-smoke-test/build.gradle#L214)、[MonolithServices](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MonolithServices.java#L47) 和 [MultiTenancySmokeTest](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java#L53)。使用本机隔离 PostgreSQL 16、Redis 8.6.1 和合成数据。单独执行这些门禁命令不会触发临时诊断。复验应对适用路径增加正式测试，保留原断言。
- **文件**　用测试库暂存表插入触发器和仅测试连接持有的事务同步锁安排顺序。等待上传阻塞且停用锁请求入队后放行。解冻后只提前 retry_at，实际恢复由调度器执行。
- **并发**　S05 通过 `PUT /system/api/tenant/members/{accountId}/roles` 提交本租户已有非空角色集，省略 owner。S08 通过 `POST /system/api/tenants` 发送相同数据。锁只用于编排交错，释放后开始计时。所有临时触发器与锁限一次性隔离库，不能在共享库执行。
- **公告和档案**　S04 经实际 STOMP 订阅和用户列表查询交叉核实，S11 的后续发布触发快照失效。S10 经管理员 `POST /accounts` 后等合成用户行和昵称同步，再对照 name。
- **上线检查**　S03 仅替换审批结果和 kubectl 读取，实际运行准入模块的参数处理与部署检查。归档测试只在临时事务内修改时间与策略，不改部署默认值。

本轮未运行完整三规格候选套件、全量模板导出、外部 CI、真实 Kubernetes 切流、物理主机退出或生产流量回放。不存在由这些本机数据推导的生产可用性或事故结论。每项关闭时需追加反例修复前后结果、适用规格、代码提交、候选摘要及未覆盖条件。
