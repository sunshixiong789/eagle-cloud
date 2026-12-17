# 故障查询、受控补偿与归档

在受控运维终端使用现有 psql service 配置，启用连接验证和最小权限。以下 service 名称为示例，工单系统提供变量。禁止把密码放入命令行、工单或仓库。单体使用同一库的分权连接，三服务分别连接所属服务的库。只接受实际事件 ID，禁止按模糊条件批量重放。

## 1. 查询和诊断

```sh
psql -X 'service=auth_observer' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -f deploy/operations/source.sql
psql -X 'service=system_observer' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -f deploy/operations/consumer.sql
```

Auth 只读角色仅授予 `SELECT ON auth_operations_event`，System 只授予 `SELECT ON sys_operations_event` 和按需的 `SELECT ON sys_upload_operations`。不给普通后台用户开通。禁止授予原表、异常、文件正文和敏感载荷读取权限。查询分别返回源记录、消费者失败摘要。源侧 COMPLETED 只说明发布完成，消费侧无死信也不足以证明业务成功。再核对账号、成员或站内信最终状态。

## 2. 补偿

修复路由、存储、数据等根因后，由相应服务所有者在受审计的独立登录会话执行。函数按调用者权限执行，已撤销 PUBLIC 执行权。普通读者没有重放能力，不能通过给读者授权基础表来启用重放。工单只填编号。每次独立操作使用不同 UUID，通信中断重试沿用原 UUID。

```sh
psql -X 'service=auth_operator' -v ON_ERROR_STOP=1 -v event_id="$EVENT_ID" -v operation_id="$OP_ID" -v record_id="$RECORD_ID" -v ticket="$TICKET" -f deploy/operations/replay.sql
psql -X 'service=system_operator' -v ON_ERROR_STOP=1 -v tenant_id="$TENANT_ID" -v operation_id="$OP_ID" -v file_id="$FILE_ID" -v ticket="$TICKET" -f deploy/operations/upload.sql
```

检查结果列 `accepted`。只有 t 表示已受理，f 须查原工单、租户、状态和标识，不可循环提交。账号仅支持注册、注销并保留原事件 ID，核对 `eagle_account_event_replay` 的前态、载荷摘要与操作者。站内信由原生产方沿用事件 ID 和业务键补发，`user_message_failure` 是失败历史，补发后核对业务记录。文件须耗尽 8 次且租约到期，核对 `sys_upload_replay` 及 `sys_upload_recovery_log` 的认领和发布。运营工具不跨服务写表。

## 3. 关键审计

账号、客户端、撤销授权删除、租户、成员、角色关系、用户和字典等表按本次迁移设置触发器。写入失败会回滚业务事务，修复后按业务幂等键重试。独立审计角色只读 `auth_change_audit` 或 `sys_change_audit` 及相应 archive。应用 DML 角色需要审计表 INSERT、生成序列所需权限及文件恢复日志写权限，不应兼有归档或删改历史权限。所有者与应用账号应分离。

表里保留表名、动作、对象、时间、数据库登录主体和可用的业务操作者、租户及角色 ID。OAuth 授权 ID 只存 SHA-256。删除、关联表和系统任务的业务操作者可能为空，需结合切面审计、请求日志和运维会话确认。切面记录不保存异常文本，敏感操作也不记录参数或 User-Agent。

归档操作员在各自数据库单独执行 `SELECT auth_archive_changes()` 或 `SELECT sys_archive_changes()`。每次事务最多搬移 500 条超过 90 天的记录，按返回数复查源表与归档表再继续。0 表示当前无可认领记录，若有并发锁稍后复查。归档保留数据，不自动销毁。出现保全要求时暂停归档，已归档记录仍纳入保全与备份。
