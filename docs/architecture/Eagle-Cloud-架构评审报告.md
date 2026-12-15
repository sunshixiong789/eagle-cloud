# Eagle Cloud 2.x 架构评审报告

[架构入口](README.md) · [整改任务](Eagle-Cloud-技术债清单.md) · 2026-12-15 · 基线 `f6267b07`

**评审意见**　保留模块化、Port/Adapter、持久化 Outbox 和工程门禁。当前不建议签收双模式正式生产能力。已复现两种用户可见的缓存错误，账号注销后的成员写入与必达事件存在静态风险，发布流程缺少单体和候选产物的验收证据。

## 证据范围

以基线提交的实现、构建、测试与工作流做静态审查。链接指向仓内文件，后续核对历史行为请查看上述提交。另用已有本地构建产物做了两个隔离实验。没有重建应用、连接真实 Redis、执行数据库并发测试、容器演练或生产压测。

评审时另有未提交的多机 Compose、短信共享状态、会话撤销、共享存储检查和跨实例冒烟等变更。它们是复核线索，不计入基线或通过证据。当前工作区的单体本地文件豁免需按部署规格重新判定。部署平台外置的配置、审批与告警不能从仓库推断。

## 按风险排列的 17 个维度

分数沿用首轮架构判断，满分 10 分。排序优先考虑租户权益、错误数据和不可验证的发布。分数不代表测试覆盖率、事故概率或发布许可。

| 维度 | 分数 | 已有依据 | 风险与下一步 |
|---|---:|---|---|
| 10 认证、授权与多租户 | 7.0 | [令牌转换](../../eagle-starter/eagle-resource-server-starter/src/main/java/com/eagle/resource/server/config/EagleJwtAuthenticationConverter.java#L41)、[切租测试](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java) | 已有切租拒绝断言，仍需测已签发令牌、刷新和并发撤权。P0-02 |
| 07 模块间通信与业务编排 | 8.0 | [注销与删除标记](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L136)、[成员写入](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L67) | 迟到的加人请求可能创建无效成员。P0-01 |
| 12 缓存与基础设施 | 6.5 | [动态租户键](../../eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/util/TenantRedisKeyResolver.java#L51)、[缓存配置](../../eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/config/RedisCacheConfig.java#L216) | 已复现共享字典清理范围不匹配和游标精度损失。P0-03 至 P0-06、P0-09 |
| 08 事件驱动与异步任务 | 7.5 | [发布处理器](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/AuthIntegrationEventPublisher.java#L28)、[进程内分发](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/InMemoryDomainEventPublisher.java#L68) | 缺匹配路由、坏载荷可能正常返回。P0-07、P0-08 |
| 15 部署与持续集成 | 6.0 | [CI](../../.github/workflows/ci.yml)、[发布工作流](../../.github/workflows/release.yml#L98) | 镜像矩阵只有三服务，发布逻辑自身未要求同一候选的冒烟。P0-11、P0-12 |
| 14 测试与架构约束 | 8.5 | [分层测试](../../eagle-starter/eagle-common-starter/src/testFixtures/java/com/eagle/common/arch/AbstractLayeredArchitectureTest.java)、[冒烟输入](../../eagle-services/eagle-smoke-test/build.gradle#L13) | 有静态边界、容器测试，单体仅见配置与装配层证据。P0-10 |
| 11 通用业务模块 | 7.5 | [文件装配](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/infrastructure/storage/FileStorageConfiguration.java)、[单体存储默认值](../../eagle-services/eagle-monolith-service/src/main/resources/application.yml) | 实例本地盘无法保证另一主机可读。分别验收精简持久卷及多实例共享。P0-13 |
| 06 数据访问与事务管理 | 7.5 | [Owner 并发测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/application/service/TenantMemberConcurrencyTest.java)、[角色查询新事务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/adapter/TenantRoleValidationAdapter.java#L64) | 直接写 Redis 跨越提交边界。嵌套事务额外占用连接。P0-06、P1-13 |
| 13 日志、监控与可观测性 | 6.5 | [抓取目标](../../eagle-services/observability/prometheus/prometheus.yml#L10)、[告警](../../eagle-services/observability/prometheus/alerts.yml#L25) | 默认清单仅三目标，需验证所有副本、HTTP 桶、有效日志级别及通知送达。P0-14、P1-09 |
| 05 六边形架构与依赖装配 | 8.5 | [角色验证端口注入](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantMemberApplicationService.java#L33)、[单体装配测试](../../eagle-services/eagle-monolith-service/src/test/java/com/eagle/monolith/config/MonolithContextWiringTest.java) | 可选依赖缺失分支应验证关键校验仍有效。随 P0-01 验收 |
| 04 轻量 DDD 与领域建模 | 8.5 | [成员创建](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/TenantMember.java#L91)、[租户状态](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/domain/model/enums/TenantStatus.java) | 单聚合不能证明账号仍存在。明确跨聚合终态和注销缓冲期的约束。P0-01、P2-01 |
| 01 底座定位与设计原则 | 7.5 | [构建地图](../../settings.gradle)、[单体设计](../../eagle-services/eagle-monolith-service/README.md) | 统一 SaaS 优先。单机与多副本分开描述故障边界。P1-06、P1-07 |
| 02 技术栈与工程化 | 9.0 | [版本目录](../../gradle/libs.versions.toml)、[BOM 适配说明](../../eagle-bom/build.gradle#L26) | 仓内记录 Redisson 与 Spring Data Redis 适配差异，升级时验证缓存与序列化。P1-01 |
| 03 模块划分与架构边界 | 9.0 | [九模块地图](../../eagle-services/docs/service-modules.md)、[模块测试](../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/ModulithArchitectureTest.java#L56) | 反转端口可保持依赖方向。避免新领域写入 base，生成模块须默认隔离。P2-07 |
| 09 API 设计与异常处理 | 8.5 | [本地化异常测试](../../eagle-starter/eagle-common-starter/src/test/java/com/eagle/common/handler/GlobalExceptionHandlerTest.java)、[分页接口](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/interfaces/controller/TenantMemberController.java#L51) | 公开 Page 序列化会绑定框架。保留旧契约样例，渐进迁移。P2-04 |
| 16 AI 辅助开发与代码生成 | 8.5 | [生成器](../../build-logic/scaffold/src/main/java/com/eagle/build/scaffold/ServiceScaffoldGenerator.java)、[导出验证](../../build-logic/scaffold/src/main/java/com/eagle/build/template/VerifyProjectTemplateTask.java) | 整仓验证任务存在，CI 和发布未见调用。需管理规则漂移。P2-09、P2-10 |
| 17 架构收敛与实施路线图 | 6.5 | [发布门禁](../../.github/workflows/release.yml#L47) | 原流程缺统一完成标准。本轮已归档决策，需逐项提交实际证据。P2-11 |

## 两个可重复的离线观察

### 共享字典清理范围

用 Spring Data Redis 4.2.0 的 RedisCacheManager、项目动态前缀解析器和记录调用的 RedisCacheWriter 替身。启用多租户，使用默认全局缓存集合，依次在 alpha、beta 读同一示例键，再在租户 0 调用区域 clear。分别对两个区域执行，观察到以下范围。

| 区域 | 两个租户的读取前缀 | 平台清理模式 |
|---|---|---|
| DICT_TYPE | `t:alpha:DICT_TYPE::`、`t:beta:DICT_TYPE::` | `t:0:DICT_TYPE::*` |
| DICT_TYPES | `t:alpha:DICT_TYPES::`、`t:beta:DICT_TYPES::` | `t:0:DICT_TYPES::*` |

[默认全局名](../../eagle-starter/eagle-common-starter/src/main/java/com/eagle/common/tenant/TenantProperties.java#L40)和[业务实际区域名](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java#L112)未精确匹配。写方的范围不覆盖另外两个租户。默认 [TTL](../../eagle-starter/eagle-redis-starter/src/main/java/com/eagle/redis/properties/RedisProperties.java#L37) 为 30 分钟，外置配置可能改变窗口。实验仅验证生成的读取和清理范围。还需要真实 Redis 验证更新、删除和并发回填。

独立的静态发现是[创建字典](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java#L47)没有与更新相同的清理逻辑。若查询 A、B 只得到 A，创建 B 后必须验证同一批次能看到 B。单独调整全局缓存名无法覆盖这个场景。

### 公告已读误判

用真实 [AnnouncementCache](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCache.java#L85) 与内存 RBucket 替身保存、回读同一用户游标，按[查询服务](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L54)使用的 isAfter 比较。输入符合[微秒列精度](../../eagle-services/eagle-system-service/src/main/resources/db/migration/system/V1__create_business_tables.sql#L625)。

| 发布时间与写入值 | 回读值 | 实际未读 | 预期未读 |
|---|---|---|---|
| `2026-12-15T10:00:00.123456` | `2026-12-15T10:00:00.123` | true | false |

另外，[全部已读](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java#L64)在事务内直接写 Redis。若之后提交失败，优先读缓存可能返回未提交游标。该回滚路径尚未实测。列表已有[提交后清理](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/infrastructure/cache/AnnouncementCacheEvictionListener.java#L28)，不覆盖用户游标。

## 需要优先验证的静态风险

1. [删除标记](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/infrastructure/persistence/JdbcAccountLifecycleAdapter.java#L18)保护迟到注册，但手动添加成员和[初始 Owner](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/service/TenantApplicationService.java#L119)未见相同保护。重放旧请求可能占用名额或影响最后 Owner 计数，不能据此认定账号能重新登录。
2. 两种模式都有 Outbox。单体没有匹配监听器时直接返回，RabbitMQ 侧[检查退回和确认](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/publisher/RabbitDomainEventPublisher.java#L120)。另有[缺账号或用户名直接返回](../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/userrole/application/service/AccountEventApplicationService.java#L67)的消费路径。不能把已接受消息等同于用户已同步。
3. [多租户冒烟](../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java)覆盖停用后切换被拒。仍要测原令牌、刷新和跨实例传播，现有证据无法给出撤权延迟上界。
4. [HTTP 延迟告警](../../eagle-services/observability/prometheus/alerts.yml#L25)使用 `http_server_requests_seconds_bucket`。未在仓内定位到明确的 HTTP 直方图启用配置，需在实际生产配置采样，核查外部注入与通知渠道。

## 文档差异

[根 README](../../README.md)提到注册、注销有 HTTP 兜底，现行 Outbox 处理器失败重抛，以处理器和 Auth 模块规则为准。现存内部接口不代表投递失败会点对点补发。Redis 与 [Gateway 局部 Caffeine](../../eagle-services/eagle-gateway-service/src/main/java/com/eagle/gateway/config/GatewayDynamicGovernanceService.java#L48)也不能证明所有缓存具有透明两级一致性。待 P2-09 统一来源。
