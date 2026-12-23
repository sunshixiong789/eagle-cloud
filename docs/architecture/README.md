# Eagle Cloud 2.x 架构与交付

**2026-12-22 第五次复评**　基线 `b7ce1d24` · [17 维核查与 V01–V13 关闭条件](Eagle-Cloud-五次复评.md) · [实测和对照记录](verification/2026-12-22-V-review.json)。[V01 恢复对账](verification/2026-12-22-V01.md)已通过三规格本机验收，详见[逐表实测](verification/2026-12-22-V01.json)。[V02–V07 六项 P1](verification/2026-12-23-V02-V07.md) 已通过本机验收，候选 `4574b16f` 三批各 38 项通过，详见[逐批证据](verification/2026-12-23-V02-V07.json)。[V08–V13 六项 P2](verification/2026-12-23-V08-V13.md) 已通过本机验收，详见[实测摘要](verification/2026-12-23-V08-V13.json)。保持候选，暂停生产切流。R05、R06 物理双机仍单列待验。

**2026-12-22 第四次复评**　基线 `d6d82146` · [17 维核查与 U01–U12 关闭条件](Eagle-Cloud-四次复评.md) · [本机实测和对照记录](verification/2026-12-22-U-review.json)。[U01–U03 三项 P0](verification/2026-12-22-U01-U03.md) 均通过本机验收和候选报告复算，详见[实测记录](verification/2026-12-22-U01-U03.json)。[U04–U09 六项 P1](verification/2026-12-22-U04-U09.md) 已通过本机验收，详见[实测记录](verification/2026-12-22-U04-U09.json)。[U10–U12 三项 P2](verification/2026-12-22-U10-U12.md) 已通过本机验收，四组 38 项同批通过，[脱敏报告复核](verification/2026-12-22-U10-U12.json)拒绝 27 个错误样本。R05、R06 物理双机继续单列待验，尚未批准生产切流。

**第三次复评进度**　[T01–T03 三项 P0](verification/2026-12-21-T01-T03.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T01-T03.json)。[T04–T13 十项 P1](verification/2026-12-21-T04-T13.md) 均通过本机验收，详见[实测记录](verification/2026-12-21-T04-T13.json)。[T14–T19 六项 P2](verification/2026-12-22-T14-T19.md) 均通过本机验收，详见[实测记录](verification/2026-12-22-T14-T19.json)。R05、R06 物理双机继续单列待验，尚未批准生产切流。

**2026-12-21 第三次复评**　基线 `0d6133d5` · [17 维核查与 T01–T19 关闭条件](Eagle-Cloud-三次复评.md) · [本机实测记录](verification/2026-12-21-T-review.json)。本轮原始清单包含 P0 3 项、P1 10 项、P2 6 项。两次分级覆盖率失败为整改前记录。

**二次复评进度**　[S01–S03 三项 P0](verification/2026-12-21-S01-S03.md)、[S04–S09 六项 P1](verification/2026-12-21-S04-S09.md)、[S10–S16 七项 P2](verification/2026-12-21-S10-S16.md)均已通过本机验收。[P0 实测](verification/2026-12-21-S01-S03.json) · [P1 实测](verification/2026-12-21-S04-S09.json) · [P2 实测](verification/2026-12-21-S10-S16.json)。下文复评数量为整改前基线。R05、R06 物理双机另列待验，尚未批准生产切流。

**二次复评基线**　2026-12-21 · `14a5678b` · [17 维二次复评与 S01–S16 关闭条件](Eagle-Cloud-二次复评.md) · [本机实测数据](verification/2026-12-21-review.json)。初始清单包含 3 项 P0、6 项 P1 和 7 项 P2。R05、R06 物理双机另列待验。

**P2 复验**　[R17–R19 公告到期、覆盖率门禁与 Redis 兼容性](verification/2026-12-17-reassessment-P2.md)

**P1 复验**　[R06、R07 高可用单体两轮复验](verification/2026-12-21-R06-R07.md) · [R05–R07 本机暂停、容量与租户混合长稳复验](verification/2026-12-20-R05-R07.md) · [复评 P1 整改、验收范围和待验项](verification/2026-12-17-reassessment-P1.md)

**P0 复验**　[复评 R01–R04 整改、验证方法和证据边界](verification/2026-12-17-reassessment-P0.md)

**首次整改后复评**　2026-12-17 · `61da69f4` · [整改后 17 维复评与风险排序](Eagle-Cloud-整改后复评.md) · [本机复查数据](verification/2026-12-17-review.json)

**首次评审**　2026-12-15 · `f6267b07` · [原始模块地图](../../eagle-services/docs/service-modules.md)

**结论**　保留现有架构与 15 个 Starter。单体与微服务在安装时二选一，执行相同的核心业务验收。2.0.0 的发布条件尚未满足。最新进度见[技术债清单](Eagle-Cloud-技术债清单.md)、[RC1 验收记录](verification/2026-12-16-RC1.md)、[P1 本机复验](verification/2026-12-17-P1.md)、[P2 本机复验](verification/2026-12-17-P2.md)和[P3 条件复核](verification/2026-12-17-P3.md)。

| 我要做什么 | 从哪里开始 |
|---|---|
| 按风险核对 17 个维度、整改项和关闭条件 | [第四次复评](Eagle-Cloud-四次复评.md) · [第三次复评](Eagle-Cloud-三次复评.md) · [二次复评](Eagle-Cloud-二次复评.md) · [首次整改后复评](Eagle-Cloud-整改后复评.md) · [首次报告](Eagle-Cloud-架构评审报告.md) |
| 选择部署规格，判断功能归属与协作路径 | [目标架构设计](Eagle-Cloud-目标架构设计.md) |
| 按 Q1–Q62 查找决策、备选方案与影响 | [13 份 ADR 索引](../adr/README.md) |
| 选择下一项任务并核对依赖 | [七阶段演进路线图](Eagle-Cloud-架构演进路线图.md) |
| 查询任务状态、影响范围和关闭条件 | [技术债清单](Eagle-Cloud-技术债清单.md) |
| 评估候选版本是否可以上线 | [生产验收标准](Eagle-Cloud-生产验收标准.md) |

## 如何判断完成度

| 状态 | 使用条件 |
|---|---|
| 已实现并验证 | 指定范围的实现已存在，有对应版本、环境和断言结果。仅复现问题不能关闭整改项 |
| 已实现但待验证 | 对应机制或候选修改存在，还缺生产配置、异常路径或双模式等证据 |
| 已决策待实施 | 目标已接受，仍需新增或修正实现 |
| 明确暂缓 | 尚未进入交付范围，记录重新评估的触发条件 |

仓库的[构建清单](../../settings.gradle)列出 15 个 Starter，这一**清单事实**已实现并验证。单体的[生产配置](../../eagle-services/eagle-monolith-service/src/main/resources/application-prod.yml)已在本机通过配置及探针复验。两种模式的候选门禁已接入，跨主机退出和剩余容量仍待验证。独立组织架构模块明确暂缓。

## 维护约定

ADR 管理决策，技术债清单管理执行状态，生产验收标准管理证据。修复后更新清单并关联提交与报告，保留基线评审中的原始证据。原始评分只用于追溯。重大方向变更另建 ADR。历史设计草案与决策冲突时，以已接受 ADR 为目标，以当前代码和测试判断已交付行为。

[新建项目与模块](../../docs/新建项目与模块指南.md) · [Starter 索引](../../docs/EagleStarter集中索引.md) · [内部 HTTP 契约](../../docs/contracts/internal/README.md) · [仓库规则](../../AGENTS.md)
