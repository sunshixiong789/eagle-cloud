# Eagle Cloud 2.x 目标架构设计

[架构入口](README.md) · [对应决策](../adr/README.md) · [当前差距](Eagle-Cloud-架构评审报告.md)

平台面向长期统一运营的 SaaS。按客户规模和可用资源在部署时选择拓扑，此后保持固定。业务开发者只维护一份业务规则，交付团队分别验证两种模式。本文描述目标，当前实现请同时核对[模块地图](../../eagle-services/docs/service-modules.md)和[技术债清单](Eagle-Cloud-技术债清单.md)。

## 技术基线

以 Java 25、Servlet、虚拟线程和 Gradle Groovy DSL 为基础。评审时采用 Spring Boot 4.2.0、Spring Cloud 2026.0.0、Spring Modulith 2.2.0、Hibernate 7 与 Jackson 3。升级前核对[版本目录](../../gradle/libs.versions.toml)、[依赖平台](../../eagle-bom/build.gradle)和 [Wrapper](../../gradle/wrapper/gradle-wrapper.properties)，按 [ADR-0012](../adr/0012-deployment-release.md) 验证兼容性。

## 部署矩阵

| 选择依据 | 精简单体 | 高可用单体 | 微服务 |
|---|---|---|---|
| 主要约束 | 资源紧张，可接受整机恢复窗口 | 需要实例容错，整体扩容即可 | 各服务有独立容量或交付需求 |
| 入口与进程 | 单个 Monolith | 负载均衡与多个 Monolith | 负载均衡，Gateway、Auth、System 独立扩缩 |
| 数据与配置 | PostgreSQL 单库分模块迁移，Redis | 共享高可用存储，具备单机退出余量 | PostgreSQL 按服务分库，Redis，Consul |
| 跨服务读 | 进程内适配器 | 进程内适配器 | 域内 HTTP ACL |
| 跨服务写 | 持久化 Outbox 与进程内分发 | 同左，验证多实例竞争和恢复 | 持久化 Outbox 与 RabbitMQ |
| 任务 | 本地调度 | 本地调度加跨实例协调 | 按需接入 XXL-JOB，任务仍须幂等 |
| 文件 | 本地持久卷和备份，或共享桶 | 共享对象存储 | 共享对象存储 |
| 运维 | 轮转或外采，进程自动拉起 | 集中日志、指标、恢复通知 | 集中采集并关联跨服务调用 |
| 参考交付 | JAR、Docker、Compose | 多主机 Compose 或 Helm | 多主机 Compose 或 Helm |

精简版的整机故障与应用进程故障分开验收。选择依据是负载和恢复需求，用户数只有结合压测数据才有意义。两种模式之间不做在线迁移、运行时切换或混合承载。

## 统一业务边界

```mermaid
flowchart TD
    Client[客户端] --> Entry[所选模式的应用入口]
    Entry --> Auth[Auth 账号与认证]
    Entry --> System[System 平台能力]
    Entry --> Domain[扩展业务领域]
    Auth --> Port[跨逻辑服务契约]
    System --> Port
    Domain --> Port
    Port --> Read[同步只读查询]
    Port --> Write[持久化集成事件]
    Read --> Local[单体进程内适配]
    Write --> Local
    Read --> Http[微服务 HTTP ACL]
    Write --> Broker[微服务 RabbitMQ]
```

图中末端是交付时的替代实现。单体去掉 Gateway 后，入口仍须承担适用的路径隔离、请求标识、限流和跨域控制。共同的验收结果由[生产验收标准](Eagle-Cloud-生产验收标准.md)定义。

| 所有者 | 允许拥有的状态和行为 | 协作约束 |
|---|---|---|
| Auth | 全局账号、身份凭据、登录、令牌与注销 | 不持有租户角色定义，签发时获取授权快照 |
| System.tenant | 租户、成员、成员角色分配与 Owner | 仅经 query、command、event 或反转 port 协作 |
| System.userrole | 用户档案、角色定义、授权快照、本地账号生命周期记录 | 通过 tenant 契约分配成员角色，提供角色验证和预置适配器 |
| System.dictionary / file | 全局字典、租户文件及发布状态 | 明确全局与租户键，文件访问校验归属 |
| System.message / realtime | 持久化消息及公告、实时投递 | 只通过既有事件和推送通道协作 |
| System.log / operations / base | 日志、受控运维入口、隔离的基础存储端口 | operations 不得跨服务改库，base 无业务反向依赖 |
| 业务领域 | 客户、合同、订单等具体业务状态 | 按领域扩展，单体装配同一业务包，不能写入平台内部表 |

## 两条必须守住的业务链路

### 创建租户和维护成员

1. 切换到目标租户作用域后启动业务事务，创建租户、预置默认角色并关联初始 Owner。缺必要端口或预置失败时整笔回滚。
2. 新增已有账号前，在本地检查账号的已知生命周期。拟沿用反转端口与账号行锁，统一账号先于租户的加锁顺序。需要远程确认时必须在事务外完成，事务内复核本地终态。不得用远程成功覆盖已确认注销。
3. 租户锁内验证可用性、重复成员、配额及角色归属。普通操作不得移除最后一位活跃 Owner。账号注销可以进入无 Owner 待接管状态，禁止自动提权。接管应留审计证据。
4. 邀请、到期与注销缓冲机制按 [ADR-0007](../adr/0007-multi-tenancy.md) 演进。所有操作保持租户绑定、数据权限和写入范围一致。

### 账号注册与注销同步

1. 聚合注册事件，同一业务事务持久化 Outbox 和稳定身份。事务回滚不得产生有效通知。
2. 按部署模式分发。登记 E1 必达路由。消费者暂时失败应可重试，永久坏消息应可调查。成功标准包含消费后的业务状态。
3. 消费者独立声明消息契约。重复投递只产生一次业务效果，已删除账号不能因迟到注册重新创建。对账和重放须保留事件身份与操作记录。
4. 缓存失效、观测日志和实时提示按各自重要程度处理。关键审计保留可靠证据。细节见 [ADR-0006](../adr/0006-event-reliability.md)。

## 扩展路径

先确定数据所有者，再按[建模等级](../adr/0003-domain-modeling.md)选择最小必要结构。先在业务域验证复用价值，必要时提取契约，最后再评估独立装配。已有能力优先查[15 个 Starter](../EagleStarter集中索引.md)。新增公共组件应说明已有方案的具体不足及两种模式的装配成本。

| 变更 | 首先检查 | 提交时应有的证据 |
|---|---|---|
| 新领域或跨模块依赖 | [边界决策](../adr/0004-module-boundaries.md) | 模块白名单、分层与回滚测试 |
| 持久化和缓存 | [事务](../adr/0005-transaction-consistency.md)、[缓存](../adr/0008-cache-infrastructure.md) | 空库、升级、租户作用域、提交与失败行为 |
| 公共 API 或消息 | [契约演进](../adr/0009-api-evolution.md) | 新旧样例、提供方与消费方回归 |
| 新运行依赖 | [双部署决策](../adr/0002-dual-deployment.md) | 两种模式的配置、可观测、降级和恢复演练 |
