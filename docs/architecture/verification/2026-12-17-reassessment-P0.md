# 2026-12-17 · 复评 P0 整改与验收

[复评基线](../Eagle-Cloud-整改后复评.md#p0--建议阻断正式发布)为 `61da69f4`，最初的负面观测保留在 [review.json](2026-12-17-review.json)。本次按安装时固定的部署方式，分别验证精简单体、高可用单体和 Gateway、Auth、System 三服务。使用本机临时容器，没有连接或停用共享环境。

## 结论与证据边界

| 项目 | 可复验结果 | 生产边界 |
|---|---|---|
| R01 冻结写入 | 三种规格的目标租户角色、文件写入均从原来的 201 变为 403。数据库中新增角色、文件和待发布行合计为零。撤销后两种创建均返回 201 | 共享锁只覆盖当前本地事务。对象存储调用在事务外，发布时重新判定 |
| R02 日志原值 | 三种规格所有应用副本均检查黑名单增删后的原始日志。Redis 故障测试检查日志和异常对象。AMQP 检查隔离日志和告警内容。采集链路只保留允许字段 | 本机以合成日志独立验证采集白名单。没有向外部通知群发送告警 |
| R03 损坏死信 | RabbitMQ 在隔离表缺失时尝试三次后停止该队列，保留 1 条就绪消息。恢复表、重启、重复投递后隔离行只有 1 条。两种单体均验证原始 Outbox 损坏、恢复与同键后续处理 | 运维恢复要先核对工单和原事件身份，禁止无证据重建事件 |
| R04 候选与部署 | 正负样例覆盖缺项、超时、丢写、错批、过期、错误回退目标、迁移漂移、标签、错服务、混装副本和部分推广失败。真实 Compose 配置解析与 Helm 渲染使用合成批准包 | 推广和 Kubernetes 运行态使用夹具模拟，Docker 另以隔离容器核对实际运行摘要。未推送版本标签、部署真实集群或签发生产批准 |

## R01 · 目标租户和事务

[可用性查询](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/tenant/application/support/TenantAvailabilityQueryImpl.java)从当前目标租户上下文取值，要求调用方已开启事务，共享锁与生命周期更新的排他锁互斥。角色写入、文件预留和删除、消息发送和已读、公告发布和撤销经过模块自己的适配器。成员变更在原租户锁下校验可用性。租户初始化、账号注销清理和审计记录保留原职责。

- [并发验证](../../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/tenant/application/service/TenantMemberConcurrencyTest.java)让生命周期变更先持有锁，业务写入等待，冻结提交后拒绝，再验证撤销、暂停和关闭。已到期租户可受控导出及续期。注销缓冲期禁止普通激活及成员导出，只可按既有期限撤销或完成关闭。
- [文件短事务](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/file/application/support/FileUploadTransactions.java)在认领和发布时重新检查。冻结期间暂存记录不可见，调度顺延 5 分钟且不扣恢复次数。已写入对象存储的内容沿用原键，恢复后只发布一次。最终关闭时保留未发布内容，按数据留存和人工处置流程处理，不自动销毁。
- [全链路验收](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java)通过平台管理员指定目标租户，核对响应、持久化结果、撤销后的正常写入和其他租户访问。锁交错、预留后冻结分别在本地事务测试中执行。

## R02 · 日志和采集

黑名单管理与提交后处理保留记录 ID、类型等必要信息。Redis 适配器记录异常类型，日志不挂载第三方异常对象。解析失败只记录队列、大小、异常类别，框架异常链不携带 Jackson 原文。账号注册死信通知移除用户名。通过 [采集脚本](../../../deploy/verification/logs.py)验证 Alloy 白名单与 Grafana、Loki、Tempo 双向跳转，保留一条允许的追踪记录，拒绝三条非法记录。测试客户端使用同版本的 Python 3.12.12 slim 镜像。

## R03 · 隔离和恢复

- [隔离策略](../../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/DeadLetterQuarantine.java)以队列、分隔字节和原始报文的 SHA-256 为幂等键。独立事务提交后确认，失败间隔为 1、2 秒。连续失败发送 `mq-dlq` 告警并停用当前死信容器，其他队列保持运行。没有注入持久化端口时同样禁止确认。
- [三服务验收](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/ProductionSmokeTest.java)只在测试库临时重命名隔离表，检查 Broker 就绪消息数、消费者数和失败日志数，恢复后连续发送相同字节。可解析但缺字段的消息仍走既有死信处理。纠正同一注册事件并重复投递后账号对应用户数为 1，错误账号或重复确认被拒，随后注销生效。
- [单体验收](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/AccountReplayProbe.java)验证 `MALFORMED_PAYLOAD` 保持 `FAILED`，不披露损坏原文。第一次演练确认同账号的后续消息会等待修复，因此保留顺序并增加校验摘要、原始事件 ID、发生时间、操作者和工单的受控恢复。两种规格均验证错误摘要被拒、恢复后完成、重复恢复无效、用户不重复、后续注销完成。参见[故障处置](../../../deploy/operations/README.md)。

重启演练还复现了同一地址对应两个健康注册的问题。System 重启并启动第二副本后，Consul 返回 3 条健康记录。三服务的生产配置改用服务名、实际注册地址和端口生成稳定 ID，保留原有的健康数量、地址非空及不重复断言。复验时三个服务各有 2 个健康地址，撤掉一组后各剩 1 个，文件下载和新登录仍可用。首次升级时按 [Consul 手册](../../../eagle-services/docs/consul-config.md)排空旧版随机注册。

## R04 · 发布和部署

[候选构建](../../../deploy/release/candidate.py)在正式推广前校验全套报告，按实际运行 ID 核对候选和回退镜像，纳入服务与 Starter 的迁移 SHA-256。测试固定读 60、写 20、退出后读 30 个样本，要求已确认的 20 笔写入零丢失，300 秒内恢复写入，旧版本写入与新版本读取一致。部分推广失败不会发布成功清单。镜像仓库的多个标签无法原子切换，部署方只能使用上一份完整批准清单。

[生产准入](../../../deploy/release/admission.py)默认将候选证据有效期设为自验收开始 24 小时，并受签收包自己有效期限制。`EAGLE_APPROVAL_SHA256` 由受保护的发布环境独立注入。HA 和三服务还核对 P1-07、P1-13 评审文件的摘要和候选关联。外部演练的真实性仍需签收人核实。使用[部署手册](../../../deploy/release/README.md)中的入口，部署前校验批准摘要，部署后再查实际镜像和健康状态。绕开仓库入口直接调用 Docker 或 Kubernetes 需要由现场权限策略约束。

本机历史 RC1 清单指向临时回环仓库，四个旧镜像不在缓存中。仅验证了旧指标的字段兼容性，未用历史报告替代本轮结果。真实同候选性能、旧镜像回退、跨主机演练及生产运行摘要仍是正式发布和生产签收所需证据。

## 验证批次

默认构建目录的常规测试报告包含 1,541 个用例，失败、错误、跳过均为 0。全仓执行 Checkstyle、JaCoCo、ArchUnit 与 Modulith。最终四组容器测试合计 38 项通过，失败、错误和跳过均为 0。精简单体与高可用单体各通过 4 项，文件恢复检查分别为 26,625 ms、420 ms。时间从本机停止写入容器算起，到原文件可读且新上传成功为止，仅代表这次文件路径的观测。

- 三服务组 27 项通过，含生产配置 16 项、多租户 4 项、历史库升级 4 项、PostgreSQL 与 MySQL 的 Outbox 2 项和网关超时 1 项。修正注册 ID 后重跑了全仓构建、覆盖率和完整三服务组。两种单体不加载这三份独立服务的生产配置。
- 独立故障组 3 项通过。将本次 XML 交给发布脚本的 `verify_metrics` 再次核对，POST 发起 1 次、GET 发起 3 次，恢复后均返回 204。连接池上限 20，内外层各 8 笔，等待数为 0。
- 发布测试 15 项、部署和可观测性验证脚本测试 30 项、Compose 入口测试 2 项通过。缓存与事件清单及规则一致性通过。
- 另在无网络的 Docker 容器中按摘要启动本机 Python 测试镜像，将 `docker inspect` 实际结果交给 `verify_docker`。正确镜像通过，单独替换引用或镜像 ID 均遭拒绝。该项只验证运行态核对函数。
- `actionlint 1.7.12` 检查 CI 和 Release。`Helm 3.18.6` 对三服务逐个 lint 和 template，按合成批准包生成的部署引用与预期一致，附加标签或替换为另一服务镜像均被拒。
- 首次冷缓存运行中，下载 MySQL 镜像占用约 9 分钟，触发三服务测试的 20 分钟上限。隔离构建目录曾令 ArchUnit 将测试类误纳入生产边界。最终批次恢复标准目录和正常测试发现规则，保留原超时、断言和覆盖率门禁。

### 本机复验命令

在仓库根目录使用 Java 25 和隔离的本机 Docker 环境。仅本批次用已有的同版本 MinIO 镜像覆盖默认拉取地址。输出中的临时镜像、日志、凭据及应用报文均不入库。

```bash
export DOCKER_CONTEXT=desktop-linux
./gradlew --offline --console=plain --max-workers=3 --continue \
  -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z \
  build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check \
  :eagle-services:eagle-smoke-test:monolithSmokeTest \
  :eagle-services:eagle-smoke-test:monolithHaSmokeTest \
  :eagle-services:eagle-smoke-test:smokeTest
./gradlew --offline --max-workers=3 :eagle-services:eagle-smoke-test:failureSmokeTest
python3 -B deploy/verification/catalog.py
python3 -B deploy/verification/rules.py
python3 -B -m unittest discover -s deploy/verification
python3 -B -m unittest discover -s deploy/release
python3 -B deploy/compose/verify.py
python3 -B deploy/compose/test_verify.py
python3 -B deploy/verification/logs.py
```
