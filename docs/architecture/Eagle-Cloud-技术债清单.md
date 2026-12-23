# Eagle Cloud 2.x 技术债清单

**2026-12-22 第五次复评**　基线 `b7ce1d24` · [17 维核查与 V01–V13 关闭条件](Eagle-Cloud-五次复评.md) · [实测和对照记录](verification/2026-12-22-V-review.json)。[V01 恢复对账](verification/2026-12-22-V01.md)已通过三规格本机验收，详见[逐表实测](verification/2026-12-22-V01.json)。[V02–V07 六项 P1](verification/2026-12-23-V02-V07.md) 已通过本机验收，候选 `4574b16f` 三批各 38 项通过，详见[逐批证据](verification/2026-12-23-V02-V07.json)。[V08–V13 六项 P2](verification/2026-12-23-V08-V13.md) 已通过本机验收，详见[实测摘要](verification/2026-12-23-V08-V13.json)。保持候选，暂停生产切流。R05、R06 物理双机仍单列待验。

**2026-12-22 第四次复评**　基线 `d6d82146` · [17 维核查与 U01–U12 关闭条件](Eagle-Cloud-四次复评.md) · [本机实测和对照记录](verification/2026-12-22-U-review.json)。[U01–U03 三项 P0](verification/2026-12-22-U01-U03.md) 均通过本机验收和候选报告复算，详见[实测记录](verification/2026-12-22-U01-U03.json)。[U04–U09 六项 P1](verification/2026-12-22-U04-U09.md) 已通过本机验收，详见[实测记录](verification/2026-12-22-U04-U09.json)。[U10–U12 三项 P2](verification/2026-12-22-U10-U12.md) 已通过本机验收，四组 38 项同批通过，[脱敏报告复核](verification/2026-12-22-U10-U12.json)拒绝 27 个错误样本。R05、R06 物理双机继续单列待验，尚未批准生产切流。

**第三次复评进度**　[T01–T03 三项 P0](verification/2026-12-21-T01-T03.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T01-T03.json)。[T04–T13 十项 P1](verification/2026-12-21-T04-T13.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T04-T13.json)。[T14–T19 六项 P2](verification/2026-12-22-T14-T19.md) 均通过本机验收，详见[实测记录](verification/2026-12-22-T14-T19.json)。R05、R06 物理双机继续单列待验，尚未批准生产切流。

**2026-12-21 第三次复评**　基线 `0d6133d5` · [17 维核查与 T01–T19 关闭条件](Eagle-Cloud-三次复评.md) · [本机实测记录](verification/2026-12-21-T-review.json)。本轮原始清单包含 P0 3 项、P1 10 项、P2 6 项。两次分级覆盖率失败为整改前记录。

**二次复评进度**　[S01–S03 三项 P0](verification/2026-12-21-S01-S03.md)、[S04–S09 六项 P1](verification/2026-12-21-S04-S09.md)、[S10–S16 七项 P2](verification/2026-12-21-S10-S16.md)均已通过本机验收。[P0 实测](verification/2026-12-21-S01-S03.json) · [P1 实测](verification/2026-12-21-S04-S09.json) · [P2 实测](verification/2026-12-21-S10-S16.json)。下文复评数量为整改前基线。R05、R06 物理双机另列待验，尚未批准生产切流。

[评审证据](Eagle-Cloud-架构评审报告.md) · [执行顺序](Eagle-Cloud-架构演进路线图.md) · [生产验收](Eagle-Cloud-生产验收标准.md)

**2026-12-21 二次复评**　[按风险排序的 S01–S16](Eagle-Cloud-二次复评.md)及[本机实测](verification/2026-12-21-review.json)以 `14a5678b` 为基线。当时列出的 3 项 P0 涉及[文件回执](Eagle-Cloud-二次复评.md#s01)、[业务黑名单](Eagle-Cloud-二次复评.md#s02)和[切流前部署检查](Eagle-Cloud-二次复评.md#s03)。P0 与其余 6 项 P1、7 项 P2 已按各自的关闭条件通过本机验收。R05、R06 的物理双机验收保留待验，独立追踪。

**复评 P2 后续**　[R17–R19 整改和本机验收](verification/2026-12-17-reassessment-P2.md)已完成。保留逐包覆盖率差距，RC1 游标跨版本切换须先停写，未授权直接滚动。

**复评 P1 后续**　[复评 P1 整改、验收范围和待验项](verification/2026-12-17-reassessment-P1.md)按 R05–R16 单独记录结果，R08–R16 已通过本机验收，[三规格初验](verification/2026-12-20-R05-R07.md)中高可用单体暂停 B 时只发出 598/600 对。[R06、R07 高可用单体两轮复验](verification/2026-12-21-R06-R07.md)均发足 600/600 对，三规格本机容量与混合压力已通过。R05 物理双机、R06 现场单机承载及连接预算仍待验。

**复评 P0 后续**　[R01–R04 整改与复验](verification/2026-12-17-reassessment-P0.md)更新下述四项的进度。原评审基线和分批验收数据继续保留。

**2026-12-17 整改后复评**　[风险排序与关闭条件](Eagle-Cloud-整改后复评.md)以 `61da69f4` 为基线。建议先阻断[注销冻结后写入](Eagle-Cloud-整改后复评.md#r01)、[日志输出敏感原值](Eagle-Cloud-整改后复评.md#r02)、[不可解析死信反复回队](Eagle-Cloud-整改后复评.md#r03)和[推广前证据缺项](Eagle-Cloud-整改后复评.md#r04)。下表保留原批次最小验收结论。P2-01 的冻结和 P0-14 的脱敏已有新反例，需补验。R05、R06 沿用 P1-07、P1-13，避免重复计数。

2026-12-15 首次登记。P0 共 14 项、P1 共 14 项、P2 共 11 项，另有 9 个 P3 方向。截至 2026-12-16，14 项 P0 均已满足清单列出的最小关闭条件。最后 8 项的代码与候选验收对应 `27afaa3a`。截至 2026-12-17，P1 本机验收通过 12 项。P1-07、P1-13 仍需独占双机演练。P2 共 11 项达到本机最小验收条件，详见 [P2 本机复验](verification/2026-12-17-P2.md)。P3 已[逐项复核](verification/2026-12-17-P3.md)，9 项均未达到启动条件，保留明确暂缓。全量生产签收仍受跨主机复验和[验收标准](Eagle-Cloud-生产验收标准.md)约束。状态针对该项的交付结果，不代表整个模块缺失。已实现但待验证的任务先补证据，若失败再修正实现。未提交改动须先核实最新基线。

**关闭规则**　使用[四种状态](README.md)，按 ID 记录修复提交、测试或演练报告、适用模式、执行日期和遗留风险。通过后把对应行改为“已实现并验证”，在表末的验收记录中关联证据。不得仅凭计划、原始问题复现或检查配置关闭行为缺陷。

## P0 发布阻断项

| ID | 影响范围与依据 | 状态 | 最小关闭条件 |
|---|---|---|---|
| P0-01 | 账号终态、成员与初始 Owner。[成员入口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L58) | 已实现并验证 | 注销已提交后重试添加、指定初始 Owner 及并发注销均无残留成员、配额或无效 Owner。缺必需验证端口要显式失败 |
| P0-02 | Auth、资源服务器、租户与角色。[授权转换](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/EagleJwtAuthenticationConverter.java#L41) | 已实现并验证 | 用旧令牌及刷新路径在多个实例测量撤权窗口，全部达到验收表，另一租户不受误伤 |
| P0-03 | 共享字典。[默认范围](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantProperties.java#L40) | 已实现并验证 | A、B 各预热单查与批查，平台更新和删除后两边均可见，普通租户私有键仍隔离。覆盖滚动升级旧键 |
| P0-04 | 字典创建与批量快照。[创建方法](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java#L47) | 已实现并验证 | 预热只返回 A 的 A/B 批查，创建 B 并提交后原查询包含 B，回滚时不出现 B |
| P0-05 | 公告已读精度。[游标编码](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L85) | 已实现并验证 | 微秒时间往返与历史缓存兼容，已读后列表和计数均正确，同一毫秒稍晚的公告仍未读 |
| P0-06 | 公告游标事务。[标记已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L64) | 已实现并验证 | 强制提交失败不得污染缓存，提交后可读，并发旧值回填不导致游标倒退 |
| P0-07 | E1 投递。[空目标分支](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisher.java#L74) | 已实现并验证 | 必达路由缺失时产生可恢复失败，恢复后业务只生效一次。允许无订阅的 E3 不受影响 |
| P0-08 | 账号消息。[缺字段处理](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L67) | 已实现并验证 | 注册缺用户名、注销缺账号均有可审计隔离记录，无假成功或无限重试。纠正后受控重放 |
| P0-09 | Redis 故障、会话与关键状态。[生产冒烟](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java) | 已实现并验证 | 模拟拒写、超时、重启。验证码、撤销、幂等和互斥不静默放行，恢复后重试无重复副作用 |
| P0-10 | 单体打包运行。[当前输入](../../eagle-services/eagle-smoke-test/build.gradle#L13) | 已实现并验证 | 用单体正式候选启动 PostgreSQL 和 Redis，验证迁移、进程内注册、登录、隔离、撤权和文件，输出独立报告 |
| P0-11 | 单体交付。[候选发布](../../.github/workflows/release.yml#L96) | 已实现并验证 | 发布清单包含可独立拉取的单体候选摘要，验证版本与运行摘要一致 |
| P0-12 | 候选产物与发布。[报告门禁](../../deploy/release/candidate.py#L134) | 已实现并验证 | 任一模式缺少同一提交及摘要的有效报告时阻断发布，已验产物按摘要推广，无二次构建 |
| P0-13 | 文件可用性。[存储装配](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java) | 已实现并验证 | 精简单体持久卷重启后可读。多实例两模式在 A 写、B 读、A 下线后内容一致，不接受仅单机可见的存储 |
| P0-14 | Auth、单体及公共日志。[单体基线](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml) | 已实现并验证 | 检查最终生产 Logger 层级与实际输出，OAuth2 子 Logger 不处于 TRACE。成功和异常样例均不含模拟敏感值 |

## P1 生产可靠性

| ID | 归属与目标 | 状态 | 验收证据 |
|---|---|---|---|
| P1-01 | Redis 与使用方，缓存分类 | 已实现并验证 | 逐区域登记权威源、租户范围、TTL、失效与回源预算，按有效配置核对，覆盖版本兼容与异常 |
| P1-02 | Auth、System、AMQP、Outbox，事件分级 | 已实现并验证 | 每类事件有等级、成功条件、重试上限、终态与重放测试 |
| P1-03 | operations，事件运维 | 已实现并验证 | 按事件 ID 查询失败、脱敏、权限拒绝、重放审计，禁止跨服务改表 |
| P1-04 | tenant、入口和各资源所有者，租户公平性 | 已实现并验证 | 单租户压满配额，另一租户符合约定 SLO，两模式均有证据 |
| P1-05 | scheduler 与任务所有者 | 已实现并验证 | 双实例竞争、中断恢复、单租户失败不影响后续租户，任务结果可查 |
| P1-06 | 三种规格的配置与探针 | 已实现并验证 | 核对生效配置、管理端口和依赖故障时摘流及恢复，避免存活探针重启风暴 |
| P1-07 | 单体及三服务多副本 | 已实现但待验证 | 撤掉一台应用机后，剩余容量、会话、文件与核心写入均达标，记录恢复时间 |
| P1-08 | common、tracing 及消息适配器 | 已实现并验证 | HTTP、进程内、异步和重试可以关联请求和事件，无租户上下文残留 |
| P1-09 | 可观测性配置与业务域 | 已实现并验证 | 各副本可见，关键指标有样本，告警与恢复通知送达，标签基数受控 |
| P1-10 | Gateway、RestClient、resilience | 已实现并验证 | 注入超时，记录总耗时及下游调用次数，符合预算并能恢复，关键写入无重放 |
| P1-11 | Auth、System、Monolith 迁移 | 已实现并验证 | 空库、历史库、回填中断、新旧应用切换及回退均验收 |
| P1-12 | 部署与数据所有者，灾备 | 已实现并验证 | 从真实备份恢复到隔离环境，核对核心数据、文件和会话撤销状态并量化 RPO/RTO |
| P1-13 | 性能与资源预算 | 已实现但待验证 | 三种规格容量报告，覆盖连接池、嵌套事务、租户混合负载与单机退出余量 |
| P1-14 | audit-log、log 及关键操作方 | 已实现并验证 | 关键审计持久化、脱敏、授权、失败恢复和归档均有测试 |

## P2 平台迭代

| ID | 归属与目标 | 状态 | 验收证据 |
|---|---|---|---|
| P2-01 | tenant，生命周期 | 已实现并验证 | 到期、续期、注销冻结、恢复资格及终态兼容迁移 |
| P2-02 | tenant，成员邀请 | 已实现并验证 | 并发接受、过期、撤销、角色限制和配额复核 |
| P2-03 | userrole 与业务域，数据范围 | 已实现并验证 | 文件域的 ALL、SELF、CUSTOM 在查询、写入和导出均受租户边界约束 |
| P2-04 | common 与接口提供方，稳定分页 | 已实现并验证 | 新旧响应契约、排序、上限、页码及错误码回归 |
| P2-05 | 各数据所有者，归档清理 | 已实现并验证 | 分批断点恢复、保留例外、暂停、重复运行与操作审计 |
| P2-06 | 运维，Loki 与 Alloy 参考方案 | 已实现并验证 | 可选启停、脱敏检索、日志与 Trace 跳转 |
| P2-07 | build-logic，模块脚手架 | 已实现并验证 | 生成样例通过边界检查，不覆盖已有文件、不扩大权限 |
| P2-08 | 构建与各模块，分级覆盖率 | 已实现并验证 | 对照 ADR-0011 输出基线差异，无放宽排除项 |
| P2-09 | 规则维护者，规范一致性 | 已实现并验证 | 校正 HTTP 兜底与缓存描述，建立规则引用及漂移检查 |
| P2-10 | CI，整仓模板持续回归 | 已实现并验证 | 定期及发布前导出新样例并通过独立构建，保存任务报告 |
| P2-11 | 架构与交付文档 | 已实现并验证 | 独立目录完成开发、部署、升级和恢复演练 |

## P3 按触发条件评估

| ID | 方向 | 状态 | 重新评估条件 | 2026-12-17 复核依据 |
|---|---|---|---|---|
| P3-01 | 部门与岗位 | 明确暂缓 | 有实际组织关系及管理需求 | [组织关系与成员归属](verification/2026-12-17-P3.md#p3-01) |
| P3-02 | 复杂数据权限 | 明确暂缓 | 基础范围无法表达已确认业务规则 | [历史部门角色拒绝授权](verification/2026-12-17-P3.md#p3-02) |
| P3-03 | 套餐与权益 | 明确暂缓 | 有商业模式，由业务领域承接 | [成员配额与权益边界](verification/2026-12-17-P3.md#p3-03) |
| P3-04 | 导入导出平台 | 明确暂缓 | 多域存在稳定且重复的批处理需求 | [日志导出与分页清单](verification/2026-12-17-P3.md#p3-04) |
| P3-05 | Webhook | 明确暂缓 | 有明确外部订阅者及投递契约 | [告警与业务订阅](verification/2026-12-17-P3.md#p3-05) |
| P3-06 | 第三方开放平台 | 明确暂缓 | 需要对外版本、配额和客户端治理 | [客户端管理与限流](verification/2026-12-17-P3.md#p3-06) |
| P3-07 | Native 深度适配 | 明确暂缓 | 实测冷启动或内存成本证明必要 | [五个 JVM 启动样本](verification/2026-12-17-P3.md#p3-07) |
| P3-08 | 独立领域服务拆分 | 明确暂缓 | 独立扩容、交付或故障隔离有实测依据 | [现有负载与连接预算](verification/2026-12-17-P3.md#p3-08) |
| P3-09 | 特定客户独立存储 | 明确暂缓 | 有明确隔离需求，先补 ADR 评估数据所有权及灾备成本 | [双租户共享恢复](verification/2026-12-17-P3.md#p3-09) |

## 验收记录

P0 的候选验收见 [RC1 验收记录](verification/2026-12-16-RC1.md)。下方保留初次实测和当时尚缺的证据，最新状态以顶部清单及各批次复验为准。

| ID | 提交与日期 | 部署规格 | 测试或演练报告 | 遗留限制 |
|---|---|---|---|---|
| P0-02 | `27afaa3a` · 2026-12-16 | 三种规格 | [撤权时限和刷新](verification/2026-12-16-RC1.md#p0-02) | 冻结、注销有短暂传播窗口，未测既有长连接强制断开 |
| P0-07 | `27afaa3a` · 2026-12-16 | 单体投递组件与微服务 | [必达路由恢复](verification/2026-12-16-RC1.md#p0-07) | 仅测试主路由缺失与重投，未覆盖所有消息种类 |
| P0-08 | `27afaa3a` · 2026-12-16 | 三种规格 | [账号事件纠正与审计](verification/2026-12-16-RC1.md#p0-08) | 数据库受控重放，运维端权限和下游结案另验 |
| P0-09 | `27afaa3a` · 2026-12-16 | 共享组件与三服务入口 | [Redis 拒写、超时与重启](verification/2026-12-16-RC1.md#p0-09) | AOF 完整且磁盘可用，未模拟持久卷损坏 |
| P0-10 | `27afaa3a` · 2026-12-16 | 精简单体、高可用单体 | [独立容器验收报告](verification/2026-12-16-RC1.md#p0-10) | 单体历史版本回退另验 |
| P0-11 | `27afaa3a` · 2026-12-16 | 四镜像 | [版本及运行摘要](verification/2026-12-16-RC1.md#p0-11) | 本机 amd64 临时仓库，未向外部发布 |
| P0-12 | `27afaa3a` · 2026-12-16 | 四组报告 | [缺证据拦截和按摘要推广](verification/2026-12-16-RC1.md#p0-12) | 未执行远端流水线和多仓库原子切换 |
| P0-13 | `27afaa3a` · 2026-12-16 | 三种规格 | [持久卷及写入副本退出](verification/2026-12-16-RC1.md#p0-13) | 同一宿主机上的隔离容器，跨主机和备份演练见 P1-07、P1-12 |

### 首轮记录

下表为首轮工作区验证记录。正式发布须在实际待推广的镜像上复验。

| ID | 提交与日期 | 部署规格 | 测试或演练报告 | 遗留限制 |
|---|---|---|---|---|
| P0-01 | `1c169c0f`、`60f484e9` · 2026-12-15 至 16 | 单体、三服务 | [成员与注销回归](#p0-01-成员与注销回归) | 保护起点为 System 落库，跨服务传播窗口另验 |
| P0-02 | `7fd416f7`、`9fe64353`、`60f484e9` · 2026-12-16 | 单体、三服务 | [撤权实测](#p0-02-撤权实测) | 尚缺完整撤权矩阵和故障验证 |
| P0-03、04 | `d34fba81` · 2026-12-16 | 单体、三服务 | [共享字典](#p0-03-及-04-共享字典) | 自定义全局缓存清单和版本切换需要部署配合 |
| P0-05、06 | `f379a2d2` · 2026-12-16 | 单体、三服务 | [公告游标](#p0-05-及-06-公告游标) | Redis 故障期间的一致性归 P0-09 |
| P0-07 | `c947ff32` · 2026-12-16 | 单体进程内分发、Auth 发布契约 | [必达事件](#p0-07-必达事件) | 仍需按真实 Outbox 验证无路由、重启、恢复及重复重放 |
| P0-08 | `d7d17205` · 2026-12-16 | 共享消费逻辑、三服务 | [坏消息](#p0-08-坏消息) | 单体失败记录、授权重放和审计仍待验收 |
| P0-09 | `d7d17205` 工作区复验 · 2026-12-16 | 三服务 | [依赖与副本](#依赖与副本) | 已测强退拒写，未覆盖所有关键状态与故障 |
| P0-10 | `60f484e9` · 2026-12-16 | 单体 | [打包运行](#p0-10-打包运行) | 待正式候选摘要和报告绑定 |
| P0-13 | `d7d17205` 工作区复验 · 2026-12-16 | 三服务 | [依赖与副本](#依赖与副本) | 单体持久卷、多主机与恢复演练待验 |
| P0-14 | `17a7681c` · 2026-12-16 | 单体、三服务双副本 | [生产日志](#p0-14-生产日志) | 仅覆盖本次生产配置和模拟凭据样本 |

### 运行范围

2026-12-16 在 JDK 25、Gradle 9.9.2 和本地 Docker 上按工作区代码执行。变更分批提交，最终业务代码对应 `d7d17205`。未推送或生成正式候选。以下是实际执行的主要命令，省略日志重定向。

```bash
./gradlew --offline build jacocoTestCoverageVerification :eagle-services:eagle-smoke-test:check --continue --max-workers=2
./gradlew --offline :eagle-services:eagle-smoke-test:check :eagle-services:eagle-smoke-test:monolithSmokeTest -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z :eagle-services:eagle-smoke-test:smokeTest --continue --max-workers=1
./gradlew --offline :eagle-services:eagle-smoke-test:check -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z :eagle-services:eagle-smoke-test:smokeTest --tests '*ProductionSmokeTest*' --max-workers=1
```

[按类汇总的 JUnit 明细](verification/2026-12-16-smoke.csv) 保留套件起始时间和每例耗时。全仓构建、静态检查和覆盖率通过。本次完整容器任务中，单体 3 项、三服务多租户 3 项、历史库升级 4 项、Outbox 数据库 2 项通过。生产配置组第一次 14/15 通过，新增死信测试首次向 RabbitMQ 管理端口发 POST 时 HTTP/2 连接提前关闭。仅把测试管理请求固定为 HTTP/1.1，重跑该组 15/15 通过。CSV 采用复跑的完整生产配置组，合计 27 项，来自两次执行。仓库不收录原始容器输出。

Outbox 独立测试仅准备 Outbox 表，PostgreSQL 16 和 MySQL 8.4 的事务回滚、重试及维护断言通过。两次关闭测试上下文时均有 `eventPublicationRegistry` 查询 `EVENT_PUBLICATION` 的 SQL 警告，后续应核对独立夹具的 Modulith 装配。不能据此认定真实业务库也存在该问题。

### P0-01 成员与注销回归

- **复现**　旧实现已消费注销事件并清空成员后，重放加人请求返回 201，恢复了活跃 Owner。另一用例中，加人也未等待尚未提交的注销标记。
- **修复**　手动加人、默认租户补建、指定初始 Owner 经 `tenant::port` 先锁账号。注销先在同一行标记终态，再按租户编码升序清理。已有删除标记返回 404 和业务码 `10001`，注册事件尚未到达时维持原行为。没有新增表或事件。回退应用会重新引入竞争，回退期间应暂停这三类写入并核对成员关系。
- **离线门禁**　System 的 `check` 和 `jacocoTestCoverageVerification`、单体与冒烟测试模块的 `check` 通过。System 408 项、单体 4 项测试通过，含缺少任一验证端口时拒绝装配以及[角色预置失败时整体回滚](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/application/service/TenantProvisioningTransactionTest.java)。
- **容器复验**　[MultiTenancySmokeTest](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java) 三项通过。在 PostgreSQL 16 上用事务行锁控制提交顺序。先加后删经 Auth、Outbox、RabbitMQ、System 清理，重放失败。先写注销标记时加人阻塞，提交后拒绝，其他账号可使用唯一名额。指定无效 Owner 后无租户、成员和角色残留。两个账号并发注销后成员清空，数据库死锁计数为零。
- **双模式补验**　12 月 16 日用同一组 3 项用例分别运行单体与三服务，均通过。单体使用进程内分发，三服务经 RabbitMQ，后者使用本机缓存的 `coollabsio/minio:RELEASE.2025-04-22T22-12-26Z`。此处只关闭 System 已记录终态后的保护，Auth 到 System 的传播时延另见 P0-02。

### P0-02 撤权实测

- **问题**　修复前，三服务停租和管理员降权后，两个 System 实例在 6 秒后仍接受原令牌。早期原始日志未保留，以下数据仅取自修复后的同轮双模式回归。
- **做法**　System 对携带租户或角色的用户令牌复核本地当前授权，Auth 拒绝为不可用账号重新签发令牌。上线前需测量复核增加的数据库负荷。回退应用会重新放行部分未过期的旧令牌。
- **采样**　[原始时序 CSV](verification/2026-12-16-P0-02.csv) 来自 `MultiTenancySmokeTest`。从管理操作成功返回后开始计时，串行直连单体或两个 System 实例。每组首轮接收均在 5 秒内，窗口结束后再测一轮。共 115 次均返回 401。下表为每组首轮的响应完成时间，含串行等待，不能推断精确的生效时刻。

| 操作 | 单体（毫秒） | System 1（毫秒） | System 2（毫秒） |
|---|---:|---:|---:|
| 停租 | 27 | 30 | 102 |
| 移除成员 | 14 | 23 | 75 |
| 管理员降权 | 17 | 40 | 87 |

- **其他路径**　冻结后的独立轮询首次观测到全部拒绝分别用时 164、236 毫秒，未计入 CSV。另测刷新后不恢复被收回的权限、另一租户仍可访问以及 WebSocket 重连被拒绝。
- **待验**　普通角色变更、单体强制登出、注销传播、独立 Auth 资源接口、浏览器会话、存量长连接及依赖故障。单体仅测一个实例。不能据此声明全链路达到撤权时限。

- **复跑记录**　一次三服务回归在停租后请求切换租户时超过 10 秒，主机同时处于高负载，不能确定唯一原因。未修改超时和撤权阈值。拆开构建与容器回归后，[复测 122 次](verification/2026-12-16-P0-02-recheck.csv) 全部返回 401，首轮最晚 73 毫秒，冻结轮询分别用时 168、177 毫秒。前后两份 CSV 各自对应一次完整通过的运行。高负载下的表现仍归 P1-13 验收。

### P0-03 及 04 共享字典

- **复现**　字典表全局共享，旧缓存按租户建键，平台更新无法清理其他租户的快照。批查 A、B 仅返回 A 时，旧创建逻辑在新增 B 后仍返回一条。
- **验证**　[Redis 键回归](../../eagle-starter/eagle-redis-starter/src/test/java/com/eagle/redis/util/TenantRedisKeyResolverTest.java) 检查两个租户字典同键、私有缓存不同键。[字典事务测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/dictionary/application/service/DictApplicationServiceTest.java) 验证跳过 v4 等历史快照、回滚保留原批查、提交后批查包含新增项。双模式均用真实 Redis 和 PostgreSQL，两个租户预热部分批查，平台新增后分别读取单查和批查，再修改、删除，两侧结果均正确。
- **发布与回退**　显式覆盖 `eagle.tenant.global-cache-names` 时纳入 `DICT_TYPE` 与 `DICT_TYPES`。新版使用 v5，旧键按原 TTL 过期。混跑期暂停字典写入，回退前仅清理旧版字典快照。未演练新旧进程同时写入。

### P0-05 及 06 公告游标

- **复现**　旧键丢失毫秒以下精度，事务回滚后仍可能留下提前推进的游标。v2 按固定宽度保存本地时间，忽略 v1 并从数据库重建。捕获原租户键，在提交后原子比较并推进。
- **验证**　两种模式均插入相差 1 微秒的公告，冷读未读数为 1，热读按发布时间倒序为未读、已读，另一租户未读数为 0。PostgreSQL 延迟约束触发器在提交时抛错，序列记录已触发，列表与计数不变。移除触发器后重试，两条均已读且未读数为 0。[事务回调单测](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCacheTenantTest.java) 检查租户切换与回滚。
- **乱序与回退**　隔离的 Redis 8.6.1 执行源码脚本，4 路并发写入，最后重放较旧值。最大值 `.123471000` 保留，剩余 TTL 为 2591999 秒。回退前清除相应版本的游标快照并回源。若数据库已提交而缓存写失败，旧值可能残留，仍需 Redis 故障恢复验证。

### P0-07 必达事件

- **复现与修复**　原实现查不到主消费者时正常返回。现在注册与注销集成事件实现 [RequiresSubscriber](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/RequiresSubscriber.java)，进程内分发只计算匹配主题与路由的主消费者。没有匹配时返回发布失败，Outbox 可保留记录并重试。事件 JSON 不变，普通事件允许无订阅。
- **验证**　[进程内分发测试](../../eagle-starter/eagle-amqp-starter/src/test/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisherTest.java) 覆盖错误主题、错误路由、仅有死信监听器和恢复主路由后重投。相同事件 ID 在恢复后收到一次。Auth 两个发布契约和失败重抛测试通过。
- **边界**　至少有一个匹配的主消费者不保证指定订阅方完成业务。RabbitMQ 模式保留 mandatory 与发布确认。回退前要核对实际绑定与未完成的 Outbox 记录，否则可能重新出现空投递成功。

### P0-08 坏消息

- **原行为**　注册缺账号或用户名、注销缺账号时仅告警并返回，消息可能被当成消费成功。现由共享应用服务在任何业务写入前抛出领域异常。内部注册补偿接口缺账号返回 400 和 `10015`，缺用户名或全空白返回 400 和 `10007`。正常幂等请求保持原行为。
- **验证**　[消费单测](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/userrole/application/service/AccountEventApplicationServiceTest.java) 验证坏载荷无写入，修正后可重放。[生产配置测试](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java) 在 RabbitMQ 注入缺用户名的注册和缺账号的注销。PostgreSQL 中对应事件各有一条 PENDING 死信，记录 4 次尝试。用相同 ID 补齐字段，重复注册后一个用户，注销后零个用户。
- **限制**　重投通过隔离测试环境的管理接口完成，未验证运维端授权、重放审计、原记录处置或单体 Outbox 重启后恢复。回退前暂停坏消息重放，保留原始失败记录。

### 依赖与副本

三服务在 Redis 拒写时强退明确失败，恢复写入后重试成功，原令牌被拒绝。双副本间验证登录、短信、文件读写和强退，撤掉一组后原文件仍可读且可重新登录。尚缺单体对应故障、Redis 超时与重启、验证码消费及幂等性、跨主机存储、核心写入对账和恢复计时。不能判定 5 分钟恢复、已确认核心写入零丢失达标。

### P0-10 打包运行

- **范围**　[单体容器](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MonolithServices.java) 使用本地打包的单体应用、生产配置、PostgreSQL 16 与 Redis 8.6.1，覆盖空库迁移、进程内注册、登录、租户隔离、撤权及文件读写。独立任务 `monolithSmokeTest` 输出 `eagle-services/eagle-smoke-test/build/reports/tests/monolithSmokeTest/index.html`。
- **待验**　正式候选、历史库升级及回退、文件重启持久性与多副本故障演练分别关联 P0-11 至 13、P1-07 和 P1-11。

### P0-14 生产日志

- **修复**　原 Auth 和单体配置合并后，授权服务器子级仍为 TRACE。生产配置对父级及子级均显式指定 WARN。回退应用时也要保留这两个生产覆盖项。
- **验证**　两个 profile 配置测试均通过。双模式执行登录、刷新和冻结后拒绝刷新，逐一读取单体及两组 Gateway、Auth、System 的容器输出。各实例均有结构化日志，未检测到授权服务器 TRACE 或被采样的密码、访问令牌及刷新令牌原文。失败报告只断言布尔值。该样本不能覆盖外部配置覆盖、日志转发与全部业务审计。

### P1 本机复验

2026-12-17 · `ed170318` · [逐项结论及范围](verification/2026-12-17-P1.md) · [实测指标](verification/2026-12-17-P1.json) · [复跑步骤](../../deploy/verification/README.md)

| ID | 状态 | 证据摘要 |
|---|---|---|
| P1-01 | 已实现并验证 | 缓存逐区 TTL、版本、降级和回源限制 |
| P1-02 | 已实现并验证 | 事件分级、终态、幂等重放与 E3 失败计数 |
| P1-03 | 已实现并验证 | 分库只读视图、拒绝越权、按工单重放与审计 |
| P1-04 | 已实现并验证 | 成员配额压满时另一租户的角色读写与分位延迟 |
| P1-05 | 已实现并验证 | 并发认领、中断续跑、租户失败隔离与受控补偿 |
| P1-06 | 已实现并验证 | 各副本管理口隔离、Redis 暂停及服务发现恢复 |
| P1-07 | 已实现但待验证 | 本机停进程和副本组通过。[双机演练](../../deploy/verification/host-drill.md)已准备，真实应用主机退出待验 |
| P1-08 | 已实现并验证 | HTTP 请求到事件、消费和重试，退出时还原上下文 |
| P1-09 | 已实现并验证 | 逐副本抓取，失联与延迟告警、恢复回执 |
| P1-10 | 已实现并验证 | 网关及客户端延迟注入、调用次数与恢复 |
| P1-11 | 已实现并验证 | 历史库、回填回滚、RC1 读写兼容 |
| P1-12 | 已实现并验证 | 两库、Redis、本地文件与 MinIO 备份还原 |
| P1-13 | 已实现但待验证 | 本机连接池、嵌套事务与混合负载通过。[负载计划](../../deploy/verification/host-drill.example.json)已预检，跨主机余量待验 |
| P1-14 | 已实现并验证 | 事务内留痕、敏感字段、读写权限、失败与归档 |

### P2 本机复验

实现 `20ac9ed0`。见[11 项验收记录](verification/2026-12-17-P2.md)、[分级差异](verification/2026-12-17-P2-coverage.md)和[运行步骤](P2-操作指南.md)。覆盖率建议值仍有 27 个包未达标。工作流已本地验证，远端调度与报告上传尚未实跑。

### P3 条件复核

复核与回归提交 `9d68d652`。见[逐项依据与启动后的验收场景](verification/2026-12-17-P3.md)和[实测数据](verification/2026-12-17-P3.json)。本轮未新增组织、商业化、开放平台等产品能力。若任一方向成为上线前提，按 ADR-0001 Q58 调整优先级。
