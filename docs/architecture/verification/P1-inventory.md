# 缓存和事件运行清单

覆盖三种规格。用 `python3 -B deploy/verification/catalog.py` 核对代码中的 Spring Cache、服务侧 Redis 客户端、Outbox 和消息监听器。它能发现现有注解和类声明写法下的清单漂移。运行时 TTL、故障、重放和业务结果另见[实测记录](2026-12-17-P1.md)。

## P1-01 缓存

并发额度按进程、按区域共享，满额拒绝并释放已有许可，不排无界队。表中列默认值，部署后要用实际配置和 TTL 复核。全局字典对所有租户同源，其他快照沿用租户前缀。没有引入本地二级缓存。

| 区域与当前键 | 权威源及范围 | 有效期及失效 | 回源和失败处理 |
|---|---|---|---|
| `DICT_TYPE` 单查 v5、`DICT_TYPES` 批查 v5 | System 字典表，全局 | 默认 1800 秒，创建、变更、删除在提交后清两区，旧版本键自然到期 | 共用 4 个回源许可。读和填充异常降级，清除失败显式上报 |
| `DASHBOARD_STATS` v4 | operations 汇总查询，在线人数按当前租户去重，平台管理员也遵循此范围 | `eagle.redis.cache-ttls` 300 秒，允许短时滞后 | 最多 2 个并发聚合，读或填充异常时返回实际查询结果 |
| AnnouncementCache 活动公告 v1 | announcement，按租户，在同一查询时刻校验发布、到期与受众 | 60 秒，命中后即时排除过期项，发布或撤回后清除 | 2 个并发回源，反序列化或 Redis 故障时重建 |
| AnnouncementCache 已读游标 v3 | user_announcement_cursor，租户和用户 | 10 秒，提交后 Lua 单调推进，旧长效键不读，固定 9 位小数 | 4 个并发回源，超过 1 秒的读不回填。提交后 Redis 拒写时按短 TTL 回源，回滚不改缓存 |
| RemoteAuthorizationAdapter 授权快照 | System 当前授权，账号和可选租户独立 | 历史格式 24 小时，成功覆盖、404 清除 | 多租户或指定租户时远端不可用即拒绝，403 不降级。仅兼容关闭多租户时的无租户快照回退。单体进程内读取 |
| RedisBlacklistCacheStore 风控名单 | Auth 表，全局按类型分组 | 集合无固定 TTL，启动预热、变更后同步 | 逐次按唯一键核对权威源，限每实例 4 个并发检查。修复漏写或残留，权威源不可用时不得授权 |
| OnlineUserAdapter 会话和撤销 | Auth 授权记录、账号会话索引、JTI 黑名单、online:v2 平台和租户有序集 | 会话和派生集按剩余寿命，撤销取不到 TTL 时 3600 秒 | 统计回源每实例最多 4 个，缺少就绪代次或读取失败返回不可用。按[在线索引](../../../eagle-services/eagle-auth-service/README.md#在线会话索引)重建 |
| RedisSmsCodeStore、SmsSendRateLimiter | 手机号、IP 的原子状态 | 发送间隔 60 秒，验证码 300 秒，IP 分钟和小时窗口 | Lua 条件取消或单次消费，不允许进程内兜底 |
| LoginAttemptService | IP 计数和封禁 | 10 分钟窗口，5 次触发 30 分钟封禁 | 权威计数，不用其他租户或实例的本地快照 |
| GatewayRateLimitFilter、GatewayDynamicGovernanceService | 入口规则和令牌桶 | 桶 TTL 为 60 秒和两倍补满时间的较大者，动态规则按配置短缓存 | 默认限流故障放行须与 Auth 强校验分开看，发验证码、鉴权和租户配额仍独立把关 |
| 幂等与分布式锁 | 业务持久化约束、Redis 协调状态，依业务键划分租户 | 令牌默认 300 秒，结果默认 86400 秒，锁按租期或看门狗维护 | 互斥失败不可假成功，结果缓存按租户、主体、操作、令牌隔离，处理中或摘要不同返回冲突。关键去重由业务唯一约束兜底 |
| WebSocketConfiguration、RedisWebSocketMessageDispatcher | 站内信和公告表，按租户和用户投递 | Pub/Sub 无 TTL，不持久化 | 不循环重试，断线重连后补拉持久化数据 |

## P1-02 事件

Outbox 采用指数退避，`max-retries=8`。分离部署中 Rabbit 模板瞬时失败最多重试 2 次，消费首次加 3 次重试，间隔从 1 秒倍增。重试分层计数，不能相加当成端到端次数。抵达队列与业务完成须分别核对。死信落库本身失败会重新入队，需修复存储故障，不能当作业务自动重放。

| 等级与归属 | 成功和终态 | 重试、补偿和验证 |
|---|---|---|
| E1 `auth.account.registered` → `AccountRegisteredMessage` | 账号、Outbox 同事务，System 首次建档。附带姓名时只发 `eagle_system_profiles`，旧载荷继续使用原路由 | 进程内失败返回 Outbox，分离部署另查死信。失败或已发布待补偿时按工单重放，保持原 ID，检查用户唯一 |
| E1 `auth.account.deleted` → `AccountDeletedMessage` | 注销终态已记录，成员与授权收敛 | 同注册。保留删除终态，晚到注册不得恢复账号。重复重放查审计和成员 |
| 预留 `auth.account.phone-changed` | 默认关闭外发，无订阅方，不计入已交付同步 | 启用前按 E1 补齐消费者、路由及契约验收。禁止用注册重放函数替代 |
| E2 `SendUserMessageMessage` | 租户内业务键唯一，空键使用 `event:<eventId>`，均缺失则隔离原件。接收人、解析分类、标题和正文固定，冲突记录 INTENT_CONFLICT。每个收件人独立键，仅首次提交后推送 | Rabbit 耗尽记录 user_message_failure 并告警，缺字段拒绝确认。由原生产方纠正后沿用原 ID、租户与业务键补发。进程内调用失败由发布方处理。见 SendUserMessageConsumerTest |
| E2 暂存文件 | 对象可读且元数据发布，暂存删除 | 5 分钟租约，后台最多 8 次，保留字节和认领历史。修复存储后按工单重新入队，见 FileUploadRecoveryTest |
| E3 auth.login → `AuthLoginMessage` | 辅助登录日志，登录主链路独立 | 异步发布失败计数，应用层不补发。Rabbit 消费耗尽查死信。见 AuthLoginLogPublisherTest 和 AuthLoginConsumerTest |
| E3 站内信创建、公告发布和撤回 | 提交后提示或失效，持久化记录可补读 | 自动重试 0 次。失败按类型计数，允许重复提示，通过列表和游标消除影响。见 MessageRealtimePushListenerTest |
| 进程内账号冻结、解冻、黑名单变更 | 安全结果按 E1 以账号、撤销或名单事实为准 | 事务后清理会话与同步缓存不单独重试，恢复时查权威源并回查旧令牌。业务变更审计同事务 |
| 进程内用户创建、更新与租户创建通知 | E3 辅助通知，业务结果以数据库提交为准 | 不重试，不人工重放。依赖方不得据此决定是否授予访问权 |

E3 重放策略是重新读业务事实或接受辅助记录缺口。禁止为提高统计完整性重复执行登录、开户或文件上传。

## R07 租户资源

下表适用于开启多租户的 System 和单体。实例级额度在重启时清零，多副本总量随分流变化。与数据库内的持久额度分别核算。下列告警信号需要接到现场监控并确认通知可达。

| 资源与来源 | 计量、释放及拒绝 | 运维信号 |
|---|---|---|
| 成员 `sys_tenant.max_members` | 租户行锁内校验，事务回滚不占名额，移除后可用。已满按成员配额错误拒绝 | 配额拒绝率及名额使用量 |
| API `eagle.tenant.traffic` | 每实例、租户、秒 100 个请求，12 个在途，成员、文件与日志共 2 个导出。MVC 在同一临界区获取额度，请求完成或转入异步时释放。超限 429，`Retry-After: 1` | 每租户每秒首次拒绝记录 WARN，监控 429。范围为已绑定租户的同步业务处理，网关、登录、内部调用和异步响应传输另计 |
| 存储 `eagle.file.tenant-quota-mb` | 默认每租户 1024 MiB，已发布和暂存一起算，租户行锁串行预留。上传失败保留待恢复，删除释放逻辑额度，回滚不占用。超限 409 / 40011 | 配额冲突率、暂存和对象桶占用、临时盘剩余量 |
| 文件大小及同步并发 | 默认每文件 8 MiB，413 / 40003。实例内单租户最多 4 路，所有租户共享 48 个按文件大小折算的许可，finally 释放。忙时 409 / 40013 | 413、40013、堆和 GC，见[文件契约](../../../eagle-services/docs/oss-minio.md) |
| 异步文件恢复 | 单实例串行处理，跨租户按行号轮流取到期任务，每批最多 32 条，行锁认领、5 分钟租约。耗尽后转人工，409 / 40010 | 重试 WARN，最老耗尽年龄，共享库积压告警由 Alertmanager 分组重试和通知恢复。永久关闭已保留行退出认领且禁止重放 |
| STOMP `eagle.websocket.tenant-session-limit` | 每实例每租户默认 100 个已认证会话。CONNECT 原子占用，重复断开只释放一次，超限发 ERROR | 拒绝日志、已认证会话数和重连率。握手阶段由入口控制 |

恢复任务按租户轮转避免一个租户占满一批，慢任务仍可能阻塞后续任务。RabbitMQ 消费线程、Outbox 扫描和账号同步保留原有服务级并发边界，未承诺按租户公平调度。未交付的通用批处理平台按条件启动。[示例负载本机初验](2026-12-20-R05-R07.md)和[高可用单体两轮复验](2026-12-21-R06-R07.md)已记录混合压力与资源曲线。实际部署按目标流量、额度和现场告警另验。

## 消息绑定清单

以下使用未加环境前缀的逻辑名，实际交换机和死信队列一起添加环境前缀。两条注册路径互斥，有姓名的消息和死信均不得回落公共通道。

| 消息 | 交换机 | 路由 | 消费组 | 死信队列 |
|---|---|---|---|---|
| AccountRegisteredMessage | eagle_auth_events | account.registered | system_account_registered | eagle_auth_events.system_account_registered.dlq |
| AccountRegisteredMessage | eagle_system_profiles | account.registered | system_account_registered | eagle_system_profiles.system_account_registered.dlq |
| AccountDeletedMessage | eagle_auth_events | account.deleted | system_account_deleted | eagle_auth_events.system_account_deleted.dlq |
| AuthLoginMessage | eagle_auth_events | auth.login | system_auth_login | eagle_auth_events.system_auth_login.dlq |
| SendUserMessageMessage | user_message_send | # | system_user_message_send | user_message_send.system_user_message_send.dlq |
