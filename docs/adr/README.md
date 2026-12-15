# Eagle Cloud 架构决策记录

[架构入口](../architecture/README.md) · [生产验收](../architecture/Eagle-Cloud-生产验收标准.md) · [执行顺序](../architecture/Eagle-Cloud-架构演进路线图.md)

2026-12-15 接受 13 份主题 ADR，覆盖七轮讨论的 62 项决策。已接受表示方向确定。实现进度以[技术债清单](../architecture/Eagle-Cloud-技术债清单.md)及对应测试证据为准。

| ADR | 主题 | 决策编号 |
|---|---|---|
| 0001 | [平台定位与范围](0001-platform-positioning.md) | Q1、Q3、Q32、Q55、Q57、Q58、Q59 |
| 0002 | [固定部署模式与故障边界](0002-dual-deployment.md) | Q2、Q4、Q6、Q7、Q8、Q13、Q18 |
| 0003 | [轻量领域建模与端口装配](0003-domain-modeling.md) | Q15、Q16 |
| 0004 | [模块归属与受控协作](0004-module-boundaries.md) | Q14、Q17 |
| 0005 | [并发控制与数据库演进](0005-transaction-consistency.md) | Q19、Q46 |
| 0006 | [事件可靠性、运维与任务调度](0006-event-reliability.md) | Q20、Q21、Q22 |
| 0007 | [租户隔离、授权和数据生命周期](0007-multi-tenancy.md) | Q5、Q11、Q12、Q26、Q27、Q28、Q29、Q30、Q31 |
| 0008 | [缓存一致性与资源预算](0008-cache-infrastructure.md) | Q9、Q10、Q39、Q40 |
| 0009 | [API 兼容演进与幂等](0009-api-evolution.md) | Q23、Q24、Q25 |
| 0010 | [日志、监控与服务目标](0010-observability.md) | Q33、Q34、Q35、Q36、Q37、Q38 |
| 0011 | [质量门禁与生产验证](0011-testing-quality.md) | Q41、Q42、Q43、Q44、Q60 |
| 0012 | [依赖、交付与版本治理](0012-deployment-release.md) | Q45、Q47、Q48、Q49、Q61 |
| 0013 | [AI 协作、代码生成与公共能力治理](0013-ai-engineering.md) | Q50、Q51、Q52、Q53、Q54、Q56、Q62 |

## 按原始决策查询

| 编号 | 已确认事项 | 记录 |
|---|---|---|
| Q1 | 以长期运营为首要目标 | [ADR-0001](0001-platform-positioning.md#q1-以长期运营为首要目标) |
| Q2 | 两种模式均正式支持 | [ADR-0002](0002-dual-deployment.md#q2-两种模式均正式支持) |
| Q3 | 评审按风险排序 | [ADR-0001](0001-platform-positioning.md#q3-评审按风险排序) |
| Q4 | 安装时固定选择 | [ADR-0002](0002-dual-deployment.md#q4-安装时固定选择) |
| Q5 | 共享存储与统一服务等级 | [ADR-0007](0007-multi-tenancy.md#q5-共享存储与统一服务等级) |
| Q6 | 单实例故障基线 | [ADR-0002](0002-dual-deployment.md#q6-单实例故障基线) |
| Q7 | 按资源提供三种规格 | [ADR-0002](0002-dual-deployment.md#q7-按资源提供三种规格) |
| Q8 | 控制中间件依赖 | [ADR-0002](0002-dual-deployment.md#q8-控制中间件依赖) |
| Q9 | 按数据语义处理 Redis 故障 | [ADR-0008](0008-cache-infrastructure.md#q9-按数据语义处理-redis-故障) |
| Q10 | 以 Redis 为主，局部使用 Caffeine | [ADR-0008](0008-cache-infrastructure.md#q10-以-redis-为主局部使用-caffeine) |
| Q11 | 撤权时限从操作成功计时 | [ADR-0007](0007-multi-tenancy.md#q11-撤权时限从操作成功计时) |
| Q12 | 默认同配额，平台可调整 | [ADR-0007](0007-multi-tenancy.md#q12-默认同配额平台可调整) |
| Q13 | 按故障场景区分灾备 | [ADR-0002](0002-dual-deployment.md#q13-按故障场景区分灾备) |
| Q14 | 按业务领域组织扩展 | [ADR-0004](0004-module-boundaries.md#q14-按业务领域组织扩展) |
| Q15 | 按行为复杂度选型 | [ADR-0003](0003-domain-modeling.md#q15-按行为复杂度选型) |
| Q16 | 只在真实边界引入抽象 | [ADR-0003](0003-domain-modeling.md#q16-只在真实边界引入抽象) |
| Q17 | 按一致性要求选择路径 | [ADR-0004](0004-module-boundaries.md#q17-按一致性要求选择路径) |
| Q18 | 单体保留逻辑服务边界 | [ADR-0002](0002-dual-deployment.md#q18-单体保留逻辑服务边界) |
| Q19 | 数据库维护业务不变量 | [ADR-0005](0005-transaction-consistency.md#q19-数据库维护业务不变量) |
| Q20 | 按业务后果分级 | [ADR-0006](0006-event-reliability.md#q20-按业务后果分级) |
| Q21 | 由 operations 提供轻量管理入口 | [ADR-0006](0006-event-reliability.md#q21-由-operations-提供轻量管理入口) |
| Q22 | 同一任务适配两种执行器 | [ADR-0006](0006-event-reliability.md#q22-同一任务适配两种执行器) |
| Q23 | 按消费者管理版本 | [ADR-0009](0009-api-evolution.md#q23-按消费者管理版本) |
| Q24 | 稳定响应契约 | [ADR-0009](0009-api-evolution.md#q24-稳定响应契约) |
| Q25 | 按风险选择幂等策略 | [ADR-0009](0009-api-evolution.md#q25-按风险选择幂等策略) |
| Q26 | 补齐退出与恢复流程 | [ADR-0007](0007-multi-tenancy.md#q26-补齐退出与恢复流程) |
| Q27 | 轻量成员邀请 | [ADR-0007](0007-multi-tenancy.md#q27-轻量成员邀请) |
| Q28 | 独立校验数据范围 | [ADR-0007](0007-multi-tenancy.md#q28-独立校验数据范围) |
| Q29 | 组织架构可选 | [ADR-0007](0007-multi-tenancy.md#q29-组织架构可选) |
| Q30 | 审计按后果分级 | [ADR-0007](0007-multi-tenancy.md#q30-审计按后果分级) |
| Q31 | 各域拥有保留与清理策略 | [ADR-0007](0007-multi-tenancy.md#q31-各域拥有保留与清理策略) |
| Q32 | 限定默认业务范围 | [ADR-0001](0001-platform-positioning.md#q32-限定默认业务范围) |
| Q33 | 统一结构化日志 | [ADR-0010](0010-observability.md#q33-统一结构化日志) |
| Q34 | 应用与采集平台解耦 | [ADR-0010](0010-observability.md#q34-应用与采集平台解耦) |
| Q35 | 关联跨执行环境的上下文 | [ADR-0010](0010-observability.md#q35-关联跨执行环境的上下文) |
| Q36 | 四层指标 | [ADR-0010](0010-observability.md#q36-四层指标) |
| Q37 | 用测量验证 SLO | [ADR-0010](0010-observability.md#q37-用测量验证-slo) |
| Q38 | 告警分级与恢复通知 | [ADR-0010](0010-observability.md#q38-告警分级与恢复通知) |
| Q39 | 按部署规格制定资源预算 | [ADR-0008](0008-cache-infrastructure.md#q39-按部署规格制定资源预算) |
| Q40 | 统一容错责任 | [ADR-0008](0008-cache-infrastructure.md#q40-统一容错责任) |
| Q41 | 分层压测与演练 | [ADR-0011](0011-testing-quality.md#q41-分层压测与演练) |
| Q42 | 七层测试 | [ADR-0011](0011-testing-quality.md#q42-七层测试) |
| Q43 | 渐进提升覆盖率 | [ADR-0011](0011-testing-quality.md#q43-渐进提升覆盖率) |
| Q44 | 按可验证程度设置门禁 | [ADR-0011](0011-testing-quality.md#q44-按可验证程度设置门禁) |
| Q45 | 稳定维护现有技术栈 | [ADR-0012](0012-deployment-release.md#q45-稳定维护现有技术栈) |
| Q46 | 分版本演进 Schema | [ADR-0005](0005-transaction-consistency.md#q46-分版本演进-schema) |
| Q47 | 按反馈时机分级 | [ADR-0012](0012-deployment-release.md#q47-按反馈时机分级) |
| Q48 | 一次构建，多环境推广 | [ADR-0012](0012-deployment-release.md#q48-一次构建多环境推广) |
| Q49 | 维护官方部署参考 | [ADR-0012](0012-deployment-release.md#q49-维护官方部署参考) |
| Q50 | 分清规则职责 | [ADR-0013](0013-ai-engineering.md#q50-分清规则职责) |
| Q51 | 长期取舍使用 ADR | [ADR-0013](0013-ai-engineering.md#q51-长期取舍使用-adr) |
| Q52 | 模块模板优先 | [ADR-0013](0013-ai-engineering.md#q52-模块模板优先) |
| Q53 | 按影响范围交付 | [ADR-0013](0013-ai-engineering.md#q53-按影响范围交付) |
| Q54 | 公共能力准入 | [ADR-0013](0013-ai-engineering.md#q54-公共能力准入) |
| Q55 | 确定 2.x 架构基线 | [ADR-0001](0001-platform-positioning.md#q55-确定-2x-架构基线) |
| Q56 | 维护现有 15 个 Starter | [ADR-0013](0013-ai-engineering.md#q56-维护现有-15-个-starter) |
| Q57 | 明确非目标 | [ADR-0001](0001-platform-positioning.md#q57-明确非目标) |
| Q58 | 按风险排优先级 | [ADR-0001](0001-platform-positioning.md#q58-按风险排优先级) |
| Q59 | 按依赖推进七个阶段 | [ADR-0001](0001-platform-positioning.md#q59-按依赖推进七个阶段) |
| Q60 | 定义 2.0.0 完成条件 | [ADR-0011](0011-testing-quality.md#q60-定义-200-完成条件) |
| Q61 | 按语义版本演进 | [ADR-0012](0012-deployment-release.md#q61-按语义版本演进) |
| Q62 | 归档本轮成果 | [ADR-0013](0013-ai-engineering.md#q62-归档本轮成果) |

## 后续维护

沿用四位递增编号。新增 ADR 写明背景、方案、影响、验收及替代的记录。被替代文件保留历史正文并链接新记录。变更同步更新目标架构、验收和受影响的规则或测试。仅调整执行状态时更新技术债与证据。
