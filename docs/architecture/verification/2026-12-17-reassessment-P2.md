# 复评 P2 整改与验收

2026-12-17 · 对照 [R17–R19 原始发现和关闭条件](../Eagle-Cloud-整改后复评.md#r17) · 整改前代码 `000ccbcd`

**三项均完成本机验收。** 三种部署规格分别运行在同一台机器的隔离容器内。本次没有试验物理主机退出、生产容量和长稳流量。[R05–R07 的剩余条件](2026-12-17-reassessment-P1.md)仍然有效。

## R17 公告到期

[查询服务](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationService.java)每次请求只读一次时钟，截到数据库的微秒精度。回源查询和缓存命中均按 `publishTime ≤ asOf < expireTime` 判断，未设置到期时间则长期有效。先校验时效，再匹配受众。列表、未读数与标记全部已读使用相同规则。Redis 快照仍保留 60 秒，不依赖到期删除通知。

- [固定时钟用例](../../../eagle-services/eagle-system-service/src/test/java/com/eagle/system/message/announcement/application/service/AnnouncementQueryApplicationServiceTest.java)覆盖到期前 1 微秒、到期点和到期后 1 微秒，包含全员、角色、标签、未来发布和永不过期的样本。另验已有游标不倒退、Redis 异常回源和事务回滚不污染缓存。
- [容器用例](../../../eagle-services/eagle-smoke-test/src/smokeTest/java/com/eagle/smoke/MultiTenancySmokeTest.java)在租户 A 预热含 8 秒有效期样本的快照。等 PostgreSQL 确认到期后，Redis 的剩余 TTL 仍为正且比预热时更短。清除该租户快照后回源复查。两个多副本规格均在另一副本读，精简单体走同一实例。

| 部署规格 | 到期前列表 / 未读 | 缓存有效且已到期 | 清除后回源 | 租户 B 未读 | A 再次标记已读 |
|---|---|---|---|---|---|
| 精简单体 | 3 / 1 | 2 / 0 | 2 / 0 | 0 | 游标保持 .123457 |
| 高可用单体 | 3 / 1 | 2 / 0 | 2 / 0 | 0 | 游标保持 .123457 |
| 三服务 | 3 / 1 | 2 / 0 | 2 / 0 | 0 | 游标保持 .123457 |

## R18 关键分支和反例

以下六组反例已在三种规格重跑，均在 `MultiTenancySmokeTest` 内断言业务结果。补充的默认测试独立运行，无需 Docker。

| 复评项 | 验证方法与通过条件 |
|---|---|
| R01 | `verifyPlatformContracts` 在注销缓冲期创建角色和上传文件均返回 403，角色、文件与文件暂存行无新增，恢复后可写 |
| R02 | 黑名单增删后 `verifyProductionLogs` 检查合成邮箱等原值未进入日志，另验查询过滤和过期清理 |
| R09 | `verifyRoleLock` 对角色删除和授权两种加锁顺序核对响应及导出引用，另验跨租户和超额所有者拒绝 |
| R10 | `verifyUploadRetry` 核对同键重试、换内容冲突和数据库计量，另验四个上传占满后同租户第五个被拒、其他租户可写、失败释放名额 |
| R16 | `verifyUploadLimits` 在 2 MiB、8 MiB 减 1 字节和 8 MiB 返回 201，超 1 字节返回 413 和 40003，含请求标识且无超限残留 |
| R17 | `verifyAnnouncementExpiry` 联合验证列表、计数、已读游标、缓存命中和数据库回源 |

新用例还覆盖短信密码重置、匿名或缺失授权凭据、撤权与认证初始化失败、文件导出范围及日志导出。字典更新测试在修复前稳定复现请求更新 101 却返回末项 102 的错误。[更新方法](../../../eagle-services/eagle-system-service/src/main/java/com/eagle/system/dictionary/application/service/DictApplicationService.java)现在返回聚合实际选中的项，测试同时核对另一项保持原值。

[分级报告](../../../deploy/verification/coverage_tiers.py)按 ADR-0011 的类别聚合并列出逐包结果。最初复评在 `61da69f4` 有 27 个包未到建议值，P0、P1 完成后在 `000ccbcd` 用当时的 19 份 XML 重算为 30 个。本次为 21 个。表中百分比由命中数和总数直接计算。

| 分类 | 建议值 | P1 后 | 本次 | 低于建议值的包数 |
|---|---|---|---|---|
| 安全关键分支 | 85% | 337/502，67.13% | 430/502，85.66% | 3 → 0 |
| 应用服务分支 | 75% | 442/676，65.38% | 551/680，81.03% | 6 → 1 |
| 核心领域分支 | 85% | 252/288，87.50% | 252/288，87.50% | 2 → 2 |
| 普通领域分支 | 75% | 121/141，85.82% | 124/141，87.94% | 2 → 1 |
| Starter 指令 | 80% | 93.50% | 93.50% | 5 → 5 |
| 基础设施指令 | 60% | 72.72% | 72.90% | 12 → 12 |

**差异门禁**　先用 `000ccbcd` 的逐文件计数对照验证，68 个文件中有 21 个计数变化，零倒退。全量构建与关闭构建缓存的强制重跑得到相同的关键文件计数，随后将 `d88f572c` 的结果锁为[持续集成基线](../../../deploy/verification/coverage-baseline.json)。[CI](../../../.github/workflows/ci.yml)对同文件下降、新增文件或净增分支不足、已登记文件消失返回失败。用例覆盖历史缺口不变、计数错误、文件消失和新增不达标。净增命中口径无法直接识别同文件内等量替换，仍需行为回归和评审。

**排除项复核**　保留 Gradle 原来的模块指令线和 `*.domain.model` 包 60% 分支线，未增加排除项。容器烟测单列，不并入默认 JaCoCo。无分支的包不算达标，接口、装配与其他仍按行为审查。差异门禁关注安全关键、核心领域、应用服务和脚本列出的写入、缓存等关键适配器。其余逐包缺口保留在 `build/reports/coverage-tiers.md`，执行 `coverage_tiers.py --check` 可重新生成。

<details>
<summary>本次仍低于建议值的 21 个包</summary>

缺口为达到目标至少还须命中的分支或指令数。字典应用服务的 1 个缺口在创建字典项后集合为空的兼容分支。保留该分支，没有通过排除源文件或制造无效聚合来提高指标。

| 包 | 分类 | 命中 / 总量 | 缺口 |
|---|---|---|---|
| `com.eagle.system.userrole.infrastructure.config` | 基础设施 | 0/257 | 155 |
| `com.eagle.common.http` | Starter | 0/79 | 64 |
| `com.eagle.system.base.infrastructure.audit` | 基础设施 | 0/69 | 42 |
| `com.eagle.system.file.infrastructure.adapter` | 基础设施 | 0/68 | 41 |
| `com.eagle.system.userrole.infrastructure.event` | 基础设施 | 0/43 | 26 |
| `com.eagle.system.userrole.infrastructure.persistence` | 基础设施 | 0/35 | 21 |
| `com.eagle.common.exception` | Starter | 107/157 | 19 |
| `com.eagle.system.log.infrastructure.audit` | 基础设施 | 0/30 | 18 |
| `com.eagle.common.lock` | Starter | 30/56 | 15 |
| `com.eagle.auth.core.infrastructure.external` | 基础设施 | 696/1180 | 12 |
| `com.eagle.common.config` | Starter | 260/337 | 10 |
| `com.eagle.system.base.infrastructure.messaging` | 基础设施 | 14/38 | 9 |
| `com.eagle.system.operations.infrastructure.config` | 基础设施 | 0/10 | 6 |
| `com.eagle.system.userrole.domain.model.valueobject` | 普通领域 | 3/10 | 5 |
| `com.eagle.common.constant` | Starter | 0/6 | 5 |
| `com.eagle.auth.core.domain.model.valueobject` | 核心领域 | 9/16 | 5 |
| `com.eagle.system.message.infrastructure.adapter` | 基础设施 | 0/4 | 3 |
| `com.eagle.auth.core.infrastructure.remote` | 基础设施 | 0/5 | 3 |
| `com.eagle.auth.core.infrastructure.persistence` | 基础设施 | 269/453 | 3 |
| `com.eagle.system.dictionary.application.service` | 应用服务 | 1/2 | 1 |
| `com.eagle.auth.core.domain.model` | 核心领域 | 135/160 | 1 |

</details>

## R19 Redis 版本边界

[制品检查和双进程探针](../../../deploy/verification/README.md#redis-版本兼容性)核对了 Auth、System、单体所带的 Redisson 4.8.0、`redisson-spring-data-41` 4.8.0 与 Spring Data Redis 4.2.0。Gateway 只带 Spring Data Redis 4.2.0。当前 Redisson 连接未实现 `jsonCommands()`，CI 拦截业务和内部依赖中的同名引用。应用继续通过现有序列化器和常规命令读写 JSON。本轮未修改依赖版本。

两个独立 JVM 加载不同单体制品，以旧、新、旧、新顺序访问同一个临时 Redis 8.6.1。验证字典注解键与单查、批查的嵌套 DTO，带认证主体的 Spring Session，Lua 限流共享，JTI 撤权与正常令牌，活动公告快照，分租户的游标和单调更新。

| 制品组合 | 模式 | 结果 |
|---|---|---|
| P1 → 当前 | `rolling` | 4 轮交替读写通过，双方使用 v3 游标 |
| RC1 → 当前 | `rolling` | 反例按预期被拒。v2 与 v3 游标不共享，首轮交接即中断 |
| RC1 ↔ 当前 | `drained` | 4 轮通过。每次交接仅清理合成用户的两个派生键，再用已知持久值重建 |

单体制品 SHA-256 如下。

| 本机样本 | 摘要 |
|---|---|
| RC1 | `c249e47509fbb4ff689f67c1b171d99d5008d4cc8710f6c3e2a6e43aac42b8bc` |
| P1 | `982f7e0b987d4fceb017ddb6eee4b96188059db5ab215fd21d3926296a9d999f` |
| 当前 | `d8db861b2bdcb3ab81caaeb6ab5c9793ded31710af6fa800e8b6cd88e4a81c76` |

动态验证覆盖制品中的公共组件和单体默认命名空间，未将两个完整应用部署到生产入口。停写演练使用合成持久值，数据库实际回源另由公告烟测覆盖。RC1 禁止直接滚动。依赖升级或启用新 API 仍须用拟发布的实际制品重新审核和验证。

## 本机复验

本机使用 JDK 25、Gradle 9.9.2 和 Docker Desktop。`d15bb61c` 修复公告时效，`44673552` 修复字典项响应，`8690db9e` 补回归断言，`d88f572c` 提供 Redis 兼容性验证，`4a140f15` 接入差异与制品门禁。

- 全仓构建、Checkstyle、架构和覆盖率验证通过。另关闭构建缓存强制重跑 19 个模块，默认测试 1,581 项通过，失败、错误、跳过均为零。
- 三种规格各 4 项多租户容器测试通过，共 12 项。烟测针对公告修正，随后新增的字典响应修复由单元回归和全仓构建验证。未重跑完整发布套件。
- 验收脚本 36 项、发布脚本 15 项、Compose 测试 2 项全部通过。缓存与事件清单、规则一致性和 CI YAML 本地解析通过。未执行远端 CI。

```sh
./gradlew --offline build jacocoTestCoverageVerification stageBootJar :eagle-services:eagle-smoke-test:check
./gradlew --offline --no-build-cache test --rerun jacocoTestCoverageVerification checkstyleMain stageBootJar :eagle-services:eagle-smoke-test:check
python3 -B deploy/verification/coverage_tiers.py --check
python3 -B deploy/verification/redis_compat.py
python3 -B deploy/verification/redis_compat.py --previous "$P1_JAR"
# 以下第一条命令在本轮 RC1 样本上必须因游标不共享而失败。
python3 -B deploy/verification/redis_compat.py --previous "$RC1_JAR"
python3 -B deploy/verification/redis_compat.py --previous "$RC1_JAR" --mode drained
./gradlew --offline --max-workers=2 -PeagleSmokeMinioImage=coollabsio/minio:RELEASE.2025-04-22T22-12-26Z \
  :eagle-services:eagle-smoke-test:monolithSmokeTest :eagle-services:eagle-smoke-test:monolithHaSmokeTest \
  :eagle-services:eagle-smoke-test:smokeTest --tests '*MultiTenancySmokeTest'
```
