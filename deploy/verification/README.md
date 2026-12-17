# P1 本机可靠性演练

从仓库根目录执行。测试新建临时容器、网络、卷和合成租户，只对本轮资源暂停 Redis、停止服务组、注入约束或恢复快照。先确认 Docker context 指向本机独占的测试引擎。不要传入生产连接、运行口令、共享环境路径或外部通知地址。脚本需要 JDK 25、Docker、Python 3、Gradle Wrapper 和可用的镜像。容器规格与主机保障的边界见[验收记录](../../docs/architecture/verification/2026-12-17-P1.md)。

## 运行和收集

```sh
mkdir -p build/p1
python3 -B deploy/verification/catalog.py
python3 -B -m unittest discover -s deploy/verification
python3 -B -m unittest discover -s deploy/release
python3 -B deploy/compose/verify.py
python3 -B deploy/compose/test_verify.py
./gradlew build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check :eagle-services:eagle-smoke-test:failureSmokeTest
python3 -B deploy/verification/recovery.py > build/p1/recovery.json
python3 -B deploy/verification/telemetry.py > build/p1/telemetry.json
python3 -B deploy/verification/reliability.py docs/architecture/verification/2026-12-16-RC1-verified.json lite ha services --full
python3 -B deploy/verification/evidence.py build/p1/recovery.json build/p1/telemetry.json > build/p1/p1.json
```

每步均须退出 0，整套报告应来自同一份代码和本轮运行。在下一次同名任务覆盖 XML 前保存摘要。只用明确可信的上一版清单和镜像。脚本核对本地镜像 ID、revision 和摘要引用，历史注册表不可用且无缓存时会拒绝演练。可选 `--offline` 使用 Gradle 本机缓存，`EAGLE_SMOKE_MINIO_IMAGE` 指定兼容的测试镜像（恢复脚本要求镜像自带 mc 命令）。省略 `--full` 仅复查选定模式的多租户用例，不得用局部报告作整套验收。脚本不会提升候选或执行远端发布。

- `lite` 在同一持久卷上停进程、重启和回退。`ha` 使用双单体副本和共享 MinIO。`services` 启动两组 Gateway、Auth、System，运行中检查注册与实际路由。容量验收同时核对所有应用连接池和 PostgreSQL 上限。
- 配额测试始终并发提交 B 租户超额请求与 A 租户读写，按最近秩计算分位数，预期拒绝单列。文件补偿测试只在临时数据库注入约束，缩短扫描周期，并推进失败租约时间，避免等待完整的生产周期。
- 依赖预算用例把连接与读超时分别调至 500、800 毫秒，慢响应延迟 3500 毫秒。测试计数器来自下游。生产默认值应单独核对，不能把本次缩短的超时当作生产配置。
- `recovery.py` 在无外网容器中从迁移建立历史数据，验证回填事务回滚、查询权限、重放及归档。冻结合成写入后获取两库自定义格式备份、Redis RDB、本地 tar 和 MinIO 对象，故意写入恢复点后的哨兵。恢复到新实例并逐项核对摘要、文件、账号状态和撤销事实，最后试写。按进程单调时钟计时，内存中转备份，退出即销毁。生产须另行验证加密备份落盘、留存、传输、一致点、密钥恢复和全站引流。
- `telemetry.py` 使用 Docker 内部网络，本地模拟两个采集目标和通知接收器。执行真实规则，保留失联 1 分钟与高延迟 3 分钟的持续条件。采集、计算改为 2 秒，速率窗口缩为 20 秒。只接收预期的两组触发与恢复回执，不接触真实值班人。

## 上线前监控接入

Prometheus 读取 `eagle-services/observability/prometheus/targets/*.json`。默认文件仅描述一组三服务，需按安装规格替换。使用每个副本可达的**独立内网管理地址**，不要把同一负载均衡地址重复登记。单体任务使用 `eagle-monolith` 与 `monolith` 标签。例子中使用内部 DNS 占位名。

```json
[
  {"targets":["app-a:18080","app-b:18080"],"labels":{"job":"eagle-monolith","service":"monolith"}}
]
```

保留不可达副本的登记才能触发失联规则。核对 `count by (job) (up{job=~"eagle-.+"})` 与目标数，再检查 up 的实际值、HTTP 直方图和实例标签。默认通知由 Grafana 维护。采用 Alertmanager 时，单独在 `receivers/alertmanagers.json` 中填入内网目标数组，例如 `[{"targets":["alertmanager:9093"]}]`，接收端开启恢复通知。避免两个系统对同一事件重复通知。未配置接收器时规则评估本身无法证明通知已送达。

## 跨主机复验

仅在可独占、可停机、已获授权的双机环境演练。分别部署双单体和两组三服务，保留独立数据库、Redis、共享存储及实际入口。冻结版本、实例地址、主机配额、流量模型与基础设施余量。用混合租户负载建立基线，保存已确认写入的业务键清单、文件摘要与会话。

从主机退出开始计时，经真实入口确认摘流、旧会话、文件读取、新文件和新写入，检查已确认业务键零缺失。恢复须不超过 300 秒。持续核对剩余副本读写分位、错误率、连接等待、嵌套事务和告警回执。恢复主机后复查重新注册及积压收敛，附原始时间序列与对账记录。完成前保留 P1-07 和 P1-13 待验。
