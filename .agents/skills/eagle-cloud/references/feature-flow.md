# Eagle Feature Flow

仅当用户明确说“按 eagle flow 走”“启动 eagle flow”或“走 eagle flow”时使用（未定义独立 slash command）。普通新增功能、修复缺陷或重构请求不要自动进入此流程。

## 六阶段流程

1. **需求澄清**：确认目标、边界、验收条件和关键取舍；存在实质性歧义时先讨论设计。
2. **计划**：读取当前项目的 `AGENTS.md`（若存在）与 `references/conventions.md`，再按 `SKILL.md` 路由读取需要的 `references/*.md`；把实现、测试和验证步骤写进计划。
3. **TDD 实现**：先写能证明行为的失败测试，再做最小实现；遵循当前服务结构与四层 DDD 边界。
4. **验证**：运行 `./gradlew checkstyleMain test`（多模块仓先跑受影响服务 `test`）；涉及 Modulith 时确认 `ModulithArchitectureTest` 通过；涉及领域分支或公共契约变更补跑 `jacocoTestCoverageVerification`。
5. **评审**：对照 `references/conventions.md` 的核心红线与高频踩坑表，检查架构边界、API、数据、安全、并发、日志、测试和兼容性。
6. **收尾**：检查 `git status -s` 与未验证项；若全部验收通过且用户未要求暂缓，仅暂存本次任务相关文件自动执行本地 `git commit`（带 scope 的 Conventional Commit，不自动 `git push`），并给出 commit hash、变更与验证摘要。

## 按阶段加载知识

- 计划阶段：先读 `references/conventions.md`，不预加载全部文档。
- 实现阶段：从 `SKILL.md` 路由表选择最少数量的 `references/*.md`（例如 RabbitMQ 读 `amqp.md`，Outbox 读 `outbox.md`，JPA 读 `data-jpa.md`，鉴权读 `resource-server.md`）。
- 验证阶段：依据实际变更范围选择 Gradle 任务（如 `checkstyleMain`、`test`、`jacocoTestCoverageVerification`）。

## 必须保持

- 每个阶段的产出要能被下一阶段验证，不能用“已完成”替代证据。
- 默认测试不得依赖真实数据库、Redis、Consul、RabbitMQ、网络或文件系统。
- 当前代码、测试与文档不一致时，以代码和测试为准，并指出差异。
- 遵循现役基础设施选型（纯 Servlet + 虚拟线程、Consul、RabbitMQ、`LogMask` 与本地事务 + Outbox），不引入 WebFlux / Reactor。
