# Eagle Cloud 2.x 技术债清单

[评审证据](Eagle-Cloud-架构评审报告.md) · [执行顺序](Eagle-Cloud-架构演进路线图.md) · [生产验收](Eagle-Cloud-生产验收标准.md)

2026-12-15 首次登记。P0 共 14 项、P1 共 14 项、P2 共 11 项，另有 9 个 P3 方向。首轮没有关闭整改项。状态针对该项的交付结果，不代表整个模块缺失。已实现但待验证的任务先补证据，若失败再修正实现。未提交改动须先核实最新基线。

**关闭规则**　使用[四种状态](README.md)，按 ID 记录修复提交、测试或演练报告、适用模式、执行日期和遗留风险。通过后把对应行改为“已实现并验证”，在表末的验收记录中关联证据。不得仅凭计划、原始问题复现或检查配置关闭行为缺陷。

## P0 发布阻断项

| ID | 影响范围与依据 | 状态 | 最小关闭条件 |
|---|---|---|---|
| P0-01 | 账号终态、成员与初始 Owner。[成员入口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L67) | 已决策待实施 | 注销已提交后重试添加、指定初始 Owner 及并发注销均无残留成员、配额或无效 Owner。缺必需验证端口要显式失败 |
| P0-02 | Auth、资源服务器、租户与角色。[授权转换](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/EagleJwtAuthenticationConverter.java#L41) | 已实现但待验证 | 用旧令牌及刷新路径在多个实例测量撤权窗口，全部达到验收表，另一租户不受误伤 |
| P0-03 | 共享字典。[默认范围](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantProperties.java#L40) | 已决策待实施 | A、B 各预热单查与批查，平台更新和删除后两边均可见，普通租户私有键仍隔离。覆盖滚动升级旧键 |
| P0-04 | 字典创建与批量快照。[创建方法](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java#L47) | 已决策待实施 | 预热只返回 A 的 A/B 批查，创建 B 并提交后原查询包含 B，回滚时不出现 B |
| P0-05 | 公告已读精度。[游标编码](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L85) | 已决策待实施 | 微秒时间往返与历史缓存兼容，已读后列表和计数均正确，同一毫秒稍晚的公告仍未读 |
| P0-06 | 公告游标事务。[标记已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L64) | 已决策待实施 | 强制提交失败不得污染缓存，提交后可读，并发旧值回填不导致游标倒退 |
| P0-07 | E1 投递。[空目标分支](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisher.java#L74) | 已决策待实施 | 必达路由缺失时产生可恢复失败，恢复后业务只生效一次。允许无订阅的 E3 不受影响 |
| P0-08 | 账号消息。[缺字段处理](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L67) | 已决策待实施 | 注册缺用户名、注销缺账号均有可审计隔离记录，无假成功或无限重试。纠正后受控重放 |
| P0-09 | Redis 故障、会话与关键状态。[生产冒烟](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java) | 已实现但待验证 | 模拟拒写、超时、重启。验证码、撤销、幂等和互斥不静默放行，恢复后重试无重复副作用 |
| P0-10 | 单体打包运行。[当前输入](../../eagle-services/eagle-smoke-test/build.gradle#L13) | 已决策待实施 | 用单体正式候选启动 PostgreSQL 和 Redis，验证迁移、进程内注册、登录、隔离、撤权和文件，输出独立报告 |
| P0-11 | 单体交付。[发布矩阵](../../.github/workflows/release.yml#L102) | 已决策待实施 | 发布清单包含可独立拉取的单体候选摘要，验证版本与运行摘要一致 |
| P0-12 | 候选产物与发布。[验证任务](../../.github/workflows/release.yml#L47) | 已决策待实施 | 任一模式缺少同一提交及摘要的有效报告时阻断发布，已验产物按摘要推广，无二次构建 |
| P0-13 | 文件可用性。[存储装配](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java) | 已决策待实施 | 精简单体持久卷重启后可读。多实例两模式在 A 写、B 读、A 下线后内容一致，不接受仅单机可见的存储 |
| P0-14 | Auth、单体及公共日志。[单体基线](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml) | 已实现但待验证 | 检查最终生产 Logger 层级与实际输出，OAuth2 子 Logger 不处于 TRACE。成功和异常样例均不含模拟敏感值 |

## P1 生产可靠性

| ID | 归属与目标 | 状态 | 验收证据 |
|---|---|---|---|
| P1-01 | Redis 与使用方，缓存分类 | 已决策待实施 | 逐区域登记权威源、租户范围、TTL、失效与回源预算，按有效配置核对，覆盖版本兼容与异常 |
| P1-02 | Auth、System、AMQP、Outbox，事件分级 | 已决策待实施 | 每类事件有等级、成功条件、重试上限、终态与重放测试 |
| P1-03 | operations，事件运维 | 已决策待实施 | 按事件 ID 查询失败、脱敏、权限拒绝、重放审计，禁止跨服务改表 |
| P1-04 | tenant、入口和各资源所有者，租户公平性 | 已决策待实施 | 单租户压满配额，另一租户符合约定 SLO，两模式均有证据 |
| P1-05 | scheduler 与任务所有者 | 已实现但待验证 | 双实例竞争、中断恢复、单租户失败不影响后续租户，任务结果可查 |
| P1-06 | 三种规格的配置与探针 | 已实现但待验证 | 核对生效配置、管理端口和依赖故障时摘流及恢复，避免存活探针重启风暴 |
| P1-07 | 单体及三服务多副本 | 已决策待实施 | 撤掉一台应用机后，剩余容量、会话、文件与核心写入均达标，记录恢复时间 |
| P1-08 | common、tracing 及消息适配器 | 已实现但待验证 | HTTP、进程内、异步和重试可以关联请求和事件，无租户上下文残留 |
| P1-09 | 可观测性配置与业务域 | 已决策待实施 | 各副本可见，关键指标有样本，告警与恢复通知送达，标签基数受控 |
| P1-10 | Gateway、RestClient、resilience | 已实现但待验证 | 注入超时，记录总耗时及下游调用次数，符合预算并能恢复，关键写入无重放 |
| P1-11 | Auth、System、Monolith 迁移 | 已实现但待验证 | 空库、历史库、回填中断、新旧应用切换及回退均验收 |
| P1-12 | 部署与数据所有者，灾备 | 已决策待实施 | 从真实备份恢复到隔离环境，核对核心数据、文件和会话撤销状态并量化 RPO/RTO |
| P1-13 | 性能与资源预算 | 已决策待实施 | 三种规格容量报告，覆盖连接池、嵌套事务、租户混合负载与单机退出余量 |
| P1-14 | audit-log、log 及关键操作方 | 已决策待实施 | 关键审计持久化、脱敏、授权、失败恢复和归档均有测试 |

## P2 平台迭代

| ID | 归属与目标 | 状态 | 验收证据 |
|---|---|---|---|
| P2-01 | tenant，生命周期 | 已决策待实施 | 到期、续期、注销冻结、恢复资格及终态兼容迁移 |
| P2-02 | tenant，成员邀请 | 已决策待实施 | 并发接受、过期、撤销、角色限制和配额复核 |
| P2-03 | userrole 与业务域，数据范围 | 已决策待实施 | ALL、SELF、CUSTOM 在查询、写入和导出均受租户边界约束 |
| P2-04 | common 与接口提供方，稳定分页 | 已决策待实施 | 新旧响应契约、排序、上限、页码及错误码回归 |
| P2-05 | 各数据所有者，归档清理 | 已决策待实施 | 分批断点恢复、保留例外、暂停、重复运行与操作审计 |
| P2-06 | 运维，Loki 与 Alloy 参考方案 | 已决策待实施 | 可选启停、脱敏检索、日志与 Trace 跳转 |
| P2-07 | build-logic，模块脚手架 | 已决策待实施 | 生成样例通过边界检查，不覆盖已有文件、不扩大权限 |
| P2-08 | 构建与各模块，分级覆盖率 | 已决策待实施 | 对照 ADR-0011 输出基线差异，无放宽排除项 |
| P2-09 | 规则维护者，规范一致性 | 已决策待实施 | 校正 HTTP 兜底与缓存描述，建立规则引用及漂移检查 |
| P2-10 | CI，整仓模板持续回归 | 已决策待实施 | 定期及发布前导出新样例并通过独立构建，保存任务报告 |
| P2-11 | 架构与交付文档 | 已实现但待验证 | 本轮完成决策与验收文档，仍需用干净环境实走开发、部署、升级与恢复指南 |

## P3 按触发条件评估

| ID | 方向 | 状态 | 重新评估条件 |
|---|---|---|---|
| P3-01 | 部门与岗位 | 明确暂缓 | 有实际组织关系及管理需求 |
| P3-02 | 复杂数据权限 | 明确暂缓 | 基础范围无法表达已确认业务规则 |
| P3-03 | 套餐与权益 | 明确暂缓 | 有商业模式，由业务领域承接 |
| P3-04 | 导入导出平台 | 明确暂缓 | 多域存在稳定且重复的批处理需求 |
| P3-05 | Webhook | 明确暂缓 | 有明确外部订阅者及投递契约 |
| P3-06 | 第三方开放平台 | 明确暂缓 | 需要对外版本、配额和客户端治理 |
| P3-07 | Native 深度适配 | 明确暂缓 | 实测冷启动或内存成本证明必要 |
| P3-08 | 独立领域服务拆分 | 明确暂缓 | 独立扩容、交付或故障隔离有实测依据 |
| P3-09 | 特定客户独立存储 | 明确暂缓 | 有明确隔离需求，先补 ADR 评估数据所有权及灾备成本 |

## 验收记录

每次追加一行，测试报告应能回溯到对应版本。当前无关闭记录。

| ID | 提交与日期 | 部署规格 | 测试或演练报告 | 遗留限制 |
|---|---|---|---|---|
