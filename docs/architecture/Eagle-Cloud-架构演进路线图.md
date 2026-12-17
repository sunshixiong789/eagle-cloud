# Eagle Cloud 2.x 架构演进路线图

[架构入口](README.md) · [技术债与关闭标准](Eagle-Cloud-技术债清单.md) · [生产验收](Eagle-Cloud-生产验收标准.md)

## 当前起点

阶段 0 交付架构文档与索引。整改从 **P0-01 账号注销终态保护** 开始，当前状态和复验结果见[技术债清单](Eagle-Cloud-技术债清单.md#验收记录)。下面的阶段号指定主要交付点，不能把前一阶段通过视为后续场景已通过。

| 阶段 | 入口与主责任范围 | 实施顺序 | 退出证据 |
|---|---|---|---|
| 0 基线归档 | 架构及文档，基线 `f6267b07` | 首次归档决策、现状与任务，登记 P2-11 的文档部分 | 17 维、62 项决策、13 份 ADR 可回查，索引无断链 |
| 1 核心正确性 | Auth、tenant、userrole、资源服务器 | P0-01 → P0-02，先确认成员终态，再验证原令牌生效窗口 | 回滚及并发用例，撤权时序报告，跨租户负例 |
| 2 缓存和事件 | 阶段 1 不变量明确，技术域与业务域共同验证 | P0-03、P0-04 → P0-05、P0-06 → P0-09。P0-07、P0-08 → P1-01、P1-02、P1-03、P1-05 | 真实缓存、任务重启和消息重放证据，异常可调查 |
| 3 双模式交付 | 候选业务行为稳定，部署与构建团队 | P0-13、P0-14、P1-06、P1-11 → P0-10、P0-11 → P0-12、P1-07 | 单体与三服务分别有可追溯产物、生产冒烟、升级及故障切换结果。P0 清零 |
| 4 可观测性与性能 | 使用阶段 3 的候选拓扑 | P1-08、P1-09 → P1-10、P1-12、P1-13。P2-06 按需 | 指标有样本、告警能送达，保存恢复计时、容量边界与性能曲线 |
| 5 SaaS 运营 | 使用阶段 4 的负载基线 | P1-04、P1-14。按上线范围提升 P2-01、P2-02、P2-03、P2-04、P2-05 | 租户争用与审计回归，追加所选生命周期场景，复测受影响的双模式和容量指标 |
| 6 工程验收 | 冻结本次候选范围 | 核对 P2-07、P2-08、P2-09、P2-10、P2-11，逐条执行生产验收 | 版本内 P1 全部关闭，模板、交付指南、摘要与报告齐备，剩余项目有明确边界 |

P3 继续按[触发条件](Eagle-Cloud-技术债清单.md#p3-按触发条件评估)逐项启动。[本轮复核](verification/2026-12-17-P3.md)保留九项暂缓。出现业务契约、容量瓶颈或客户隔离要求时，由责任域补充可验证的场景，再按上线影响排期。P2 的整仓模板工作流已接入，发布仍需留存当次执行证据。阶段 3 后任何产物变化都要重新绑定证据。

## 第一个任务怎样开始

**范围**　仅处理已确认注销的账号与租户成员资格。保留现有默认租户初始化、无 Owner 待接管和退租保护规则。

1. 阅读[注册和注销处理](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L64)、[生命周期持久化](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/persistence/JdbcAccountLifecycleAdapter.java#L18)、[成员写入](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L67)、[租户初始化](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantApplicationService.java#L119)以及[成员清理](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantMembershipCommandImpl.java#L112)。画出“账号锁 → 按编码排序的租户锁”的既有路径。
2. 在[应用服务测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/application/service/TenantMemberApplicationServiceTest.java)和[并发测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/application/service/TenantMemberConcurrencyTest.java)附近先补失败用例。注销提交后重放添加请求，随后尝试以相同账号创建租户 Owner。分别断言无新增活跃成员、无配额变化、无残留角色和租户。
3. 在 PostgreSQL 下安排注销和加人两种提交次序。先加后删应清理，先删后加应拒绝。验证同租户其他账号仍可加入、不同租户并发注销无死锁。区分尚未同步的账号与已有删除标记的账号。
4. 优先评估现有 tenant::port 依赖反转方式。实现不得跨域访问 Repository、放宽角色校验或在数据库事务中调用 Auth。对目标模式执行相关构建、架构和行为测试。
5. 提交时记录受影响入口、锁顺序、错误契约、回滚证据与未覆盖环境。缺任一实质证据时保留待验证状态。

## 每项任务的交付方式

复制以下内容到任务或 PR 描述中，具体断言从技术债清单引用。每次只实施一个可独立验证的改动。

```text
任务 ID 与当前基线
影响的模块、契约、数据和部署规格
前置依赖、必须保持的业务规则、范围外事项
复现条件及预期失败断言
实施方案、兼容窗口与回退方式
离线命令、容器用例、演练环境与结果链接
提交、产物摘要、尚未验证的场景
```

按[仓库约束](../../AGENTS.md)保护已有修改。编译、静态和行为验收按影响范围完成后，仅提交本任务内容。无法验证时记录阻塞原因。正式发布按 [ADR-0012](../adr/0012-deployment-release.md) 从 SNAPSHOT 进入 RC，同一候选通过全部门禁后发布 2.0.0。
