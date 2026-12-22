# 故障查询、受控补偿与归档

在受控运维终端使用现有 psql service 配置，启用连接验证和最小权限。以下 service 名称为示例，工单系统提供变量。禁止把密码放入命令行、工单或仓库。单体使用同一库的分权连接，三服务分别连接所属服务的库。只接受实际事件 ID，禁止按模糊条件批量重放。

## 1. 查询和诊断

```sh
psql -X 'service=auth_observer' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -f deploy/operations/source.sql
psql -X 'service=system_observer' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -v tenant_id="$TENANT_ID" -f deploy/operations/consumer.sql
```

Auth 只读角色仅授予 `SELECT ON auth_operations_event`，System 只授予 `SELECT ON sys_operations_event` 和按需的 `SELECT ON sys_upload_operations`。不给普通后台用户开通。禁止授予原表、异常、文件正文和敏感载荷读取权限。查询分别返回源记录、消费者失败摘要。源侧 COMPLETED 只说明发布完成，消费侧无死信也不足以证明业务成功。再核对账号、成员或站内信最终状态。

System 升级到 V202612220005 后，工单审批通过的 DBA 还须按实际查询时的 `current_user` 配置范围。例如用 psql 绑定角色名和单个租户，执行 `INSERT INTO sys_operations_tenant_scope(reader,tenant_id) VALUES (:'observer', :'tenant_id')`。撤权时删除对应行，角色回收前清除授权。默认看不到任何记录，空串只用于单独获批的无租户记录。脚本省略 tenant_id 仅查已授权范围。用租户、来源、分类和 failure_id 对应历史行，不授予授权表或失败原表的查询权。

## 2. 补偿

修复路由、存储、数据等根因后，由相应服务所有者在受审计的独立登录会话执行。函数按调用者权限执行，已撤销 PUBLIC 执行权。普通读者没有重放能力，不能通过给读者授权基础表来启用重放。工单只填编号。每次独立操作使用不同 UUID，通信中断重试沿用原 UUID。

```sh
psql -X 'service=auth_operator' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -v operation_id="$OP_ID" -v record_id="$RECORD_ID" -v ticket="$TICKET" -f deploy/operations/replay.sql
psql -X 'service=system_operator' -v ON_ERROR_STOP=1 -v tenant_id="$TENANT_ID" -v operation_id="$OP_ID" -v file_id="$FILE_ID" -v ticket="$TICKET" -f deploy/operations/upload.sql
```

检查结果列 `accepted`。只有 t 表示已受理，f 须查原工单、租户、状态和标识，不可循环提交。账号仅支持注册、注销并保留原事件 ID，核对 `eagle_account_event_replay` 的前态、载荷摘要与操作者。站内信先在授权租户核对该来源的全部失败历史。仅 `DELIVERY_FAILED` 且确认原意图后，由原生产方沿用事件 ID 和业务键重投并核对业务结果。出现 `INTENT_CONFLICT` 时停止自动补发，人工核对原收件人与上游意图，保留原记录。确需另一笔投递时单独审批并使用新业务键。文件须耗尽 8 次且租约到期，核对 `sys_upload_replay` 及 `sys_upload_recovery_log` 的认领和发布。运营工具不跨服务写表。

### 已归档的账号事件

源端完成只代表投递成功。用同一个事件 ID 查两端，确认消费端状态与实际业务结果。`source.sql` 返回 `archived`，只读账号无需任何底表权限。源端快照保留在受限库内，禁止导出原始载荷。`completed` 策略仍默认暂停，启用前按原审批要求演练恢复。

注册和注销事件继续使用 `replay.sql`。由 Auth 所有者在独立登录会话操作。函数使用调用者权限，涉及归档行锁和删除、写入 `auth_replayed_snapshot`、恢复 Outbox 以及原有校验与审计。不要将这些权限授予只读账号。先核对工单、事件与账号当前状态。任何错误整体回滚。成功后原记录 ID 和事件 ID 保持不变，快照按操作号保存原批次及归档时刻。后续按新的完成时间再次归档。

同操作号重试返回 false，先对照 `eagle_account_event_replay` 核实，不得通过换号反复投递。消费侧死信应在确认业务结果后按原流程结案。回退应用前先停止补偿，保留两类快照与审计。

### 损坏载荷

发现 `mq-dlq` 告警时先按队列和摘要核对状态。System 操作员按 `sys_amqp_quarantine.fingerprint` 查询 `queue_name, captured_at, replay_event_id, resolved_at`，禁止在工单中粘贴 `payload`。隔离存储连续失败三次后，检查对应队列的消费者和积压。恢复表及权限后重启受影响 System 副本，确认原消息落库且队列排空，再处理补偿。普通读者不授予原表权限。

- RabbitMQ 的原始字节存放在受限表内。由源服务核实原事件标识并执行上面的审计重放。核对业务结果后，System 操作员执行 `SELECT sys_resolve_account_quarantine(:'fingerprint', :'event_id'::uuid, :'account_id'::bigint)` 记录人工关联，首次成功返回 true。该函数检查队列类别和账号最终状态，原报文与事件的对应关系由工单复核。禁止从损坏字节直接发消息。
- Auth 的 `outbox_record` 出现 `failure_reason='MALFORMED_PAYLOAD'` 时按日志中 `recordId` 定位。后续同键记录等待修复。操作员核对 `encode(sha256(convert_to(payload,'UTF8')), 'hex')` 和受信备份中的原事件 ID、发生时间。执行 `SELECT eagle_restore_account_event(:'operation_id'::uuid, :'record_id', :'sha256', :'event_id'::uuid, :'occurred_on'::timestamp, :'ticket')`。只支持注册或注销。函数按记录键与当前账号主数据重建最小载荷，记录工单和损坏原文摘要，注册的可选资料应另行核对。无可信原身份或主数据不一致时保留待查。禁止随意生成新身份。非账号消息按各自业务流程恢复。
- 核对重放记录、同键后续消息和最终成员状态。跨服务部署分别使用 Auth 与 System 的操作员连接，单体在同库执行相同权限划分。

## 3. 关键审计

账号、客户端、撤销授权删除、租户、成员、角色关系、用户和字典等表按本次迁移设置触发器。写入失败会回滚业务事务，修复后按业务幂等键重试。独立审计角色只读 `auth_change_audit` 或 `sys_change_audit` 及相应 archive。应用 DML 角色需要审计表 INSERT、生成序列所需权限及文件恢复日志写权限，不应兼有归档或删改历史权限。所有者与应用账号应分离。

表里保留表名、动作、对象、时间、数据库登录主体和可用的业务操作者、租户及角色 ID。OAuth 授权 ID 只存 SHA-256。删除、关联表和系统任务的业务操作者可能为空，需结合切面审计、请求日志和运维会话确认。切面记录不保存异常文本，敏感操作也不记录参数或 User-Agent。

归档操作员在各自数据库单独执行 `SELECT auth_archive_changes()` 或 `SELECT sys_archive_changes()`。每次事务最多搬移 500 条超过 90 天的记录，按返回数复查源表与归档表再继续。0 也可能表示暂停、保留例外、重复请求或并发锁，检查策略和运行记录后再决定是否重跑。归档保留数据，不自动销毁。出现保全要求时暂停归档，已归档记录仍纳入保全与备份。
## 所有者归档

执行新迁移前停用旧版直接清理任务，停止仍会清理的旧节点。平台 Auth 和单体使用 `eagle.outbox.retention.mode=managed`，System 和单体关闭 `eagle.log.cleanup.enabled`。旧二进制回退时同样要隔离其删除权限，避免忽略新配置。按合同审批后逐类启用。未经审批保持暂停，并监控源表容量。当前实现将记录移动到同库归档，源表减少，但归档仍占用存储。归档库、导出、备份须采用与原数据同级的访问控制及加密策略。

| 所有者 | 类别 | 最短保留 | 源数据 |
|---|---|---|---|
| Auth、System | changes | 90 天 | 关键变更转入原 change_archive，保留原序号 |
| Auth、System | audit | 180 天 | 普通审计。单体共享表只由 System 处理 |
| Auth | completed | 7 天 | 只移动有完成时间的 COMPLETED，失败和待投递记录保留 |
| System | login | 90 天 | 登录、登出 |
| System | runtime | 30 天 | 其他 sys_log 记录 |

函数按调用者权限执行。仅向受控归档角色授予函数执行、策略和保留例外表所需的锁及读写权限、源表认领和删除权限、归档及运行台账写入权限。禁止向 Web 账号授予归档操作权限。以下示例使用独立 System 管理连接，`psql` 调用方提供审批单号、源表主键和本批 UUID。所有时间按 UTC，建议在作业级配置锁超时和语句超时。

```sql
INSERT INTO sys_retention_hold(kind, source_id, ticket) VALUES ('login', :'source_id', :'ticket');
UPDATE sys_retention_policy SET keep_days=180, paused=false WHERE kind='login';
SELECT sys_retention_batch(:'request_id'::uuid, 'login', 100, :'ticket');
SELECT request_id, kind, ticket, executed_by, cutoff, moved
  FROM sys_retention_run WHERE request_id=:'request_id'::uuid;
UPDATE sys_retention_policy SET paused=true WHERE kind='login';
```

由所有者作业逐批提交，每批 1–500 行。重试同一批复用 UUID，核对台账。下一批换 UUID。源记录、归档和台账同事务，回滚后可以从未归档的最早记录续跑。暂停在当前批结束后生效。保全审批解除后按类别与主键移除例外，下一批会重新检查以前跳过的记录。Auth 使用 `auth_retention_*`。关闭租户的业务数据、文件对象、幂等窗口及关键审计归档不在自动销毁范围内。

## System 变更责任链

按授权使用 `sys_change_history` 视图，按 `request_id`、`tenant_id`、`seq` 核对 `actor_id`、`action`、`before_state`、`after_state`、`archived`。视图沿用调用人权限，需要对视图和两个审计表明确授予只读权限。后台任务或人工 SQL 缺少用户上下文时同时核对 `db_principal`，历史记录不反向推定操作者。数据库会话有权设置自定义参数，应用连接不应分发给人工查询者。

升级后核查历史数据。以下 SQL 只读，命中后先与权威账号、工单和租户所有者核对，避免误删唯一 Owner 或误恢复已注销账号。

```sql
SELECT m.tenant_id, m.account_id, m.owner
FROM sys_tenant_member m LEFT JOIN sys_user u ON u.account_id=m.account_id
LEFT JOIN sys_account_lifecycle a ON a.account_id=m.account_id
WHERE m.status='ACTIVE' AND (u.id IS NULL OR a.deleted);
SELECT m.tenant_id, r.member_id, r.role_id
FROM sys_tenant_member_role r LEFT JOIN sys_tenant_member m ON m.id=r.member_id
LEFT JOIN sys_role s ON s.id=r.role_id AND s.tenant_id=m.tenant_id
WHERE s.id IS NULL;
```

## 永久关闭租户的暂存文件

查询 `sys_upload_operations` 的 `tenant_id`、`file_id`、`retained_at`，按租户和文件编号与 `sys_upload_recovery_log` 中的 `RETAINED` 对照。确认已保留的行退出扫描、原文件未发布且仍计入配额。不要对它调用 `sys_retry_upload`，函数会拒绝。保留时间、对象和备份处置按数据留存审批单独执行，禁止为消除告警直接删行。已经耗尽、尚未标记保留的记录仍需单独复核租户终态和原工单。
