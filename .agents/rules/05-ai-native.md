# 05 · AI 原生底座（`@eagle/ai`）接入规范

- **零前端密钥**：前端严禁存放任何大模型 API Key 或直连公网模型提供商；所有推理请求统一经后端网关（默认 `runtimeConfig.aiEndpoint`）走流式协议转发，自动继承 Bearer Token、`Accept-Language` 与 `traceparent`。
- **多租户会话硬隔离**：所有对话历史与上下文按 `(userId, tenantId)` 隔离存储；监听 `tenant:switched` 与 `auth:logged-out` 事件自动切换或清空活跃会话，严防跨租户 Prompt 泄露。
- **只读页面上下文（`aiContext`）**：
  - 业务页面通过 `useRegisterAiContext` 注册当前页面的脱敏摘要（模块名、筛选条件、选中 ID/标题等）；严禁将密码、完整手机号、Token 或大段敏感明细注入上下文。
- **受控动作工具（`aiTools`）**：
  - 每个前端工具必须声明 Zod v4 `inputSchema`、所需 `roles` / `permissions` 与 `riskLevel: 'read' | 'write'`。
  - `read` 类动作校验 RBAC 后可自动执行；`write` 类动作（填充/提交表单、修改状态、删除/审批）**必须经过人工确认卡片（Human-in-the-loop）**，由用户显式确认后方可触发。
- **流式可视化**：AI 回复中的结构化图表块统一使用 `@antv/gpt-vis` 渲染，自动适配浅色/暗黑模式。
