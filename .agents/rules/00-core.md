# 00 · 核心编码与测试规范

- **语言与工具链**：React 19、TypeScript 5.9 (`strict: true` + `noUncheckedIndexedAccess: true`)、Biome 格式化与 Lint、Vitest 测试。
- **反幻觉原则**：修改代码前必须先阅读相邻模块、类型定义和 `package.json` 中的实际依赖版本；不凭旧版 React 18 / AntD v5 / Zod v3 / MSW v1 记忆编写 API。
- **零 `any` 纪律**：严禁在业务与底座代码中随意引入 `any`；外部 JSON 或 AI 工具入参必须经 `z`（Zod v4）校验后再消费。
- **测试要求**：
  - 公共能力变更必须补充 Vitest 单测（离线可跑，HTTP 拦截统一走 MSW `@eagle/mocks/server`）。
  - 每次提交前必须执行 `pnpm check`（`lint` + `typecheck` + `test` + `build`）。
