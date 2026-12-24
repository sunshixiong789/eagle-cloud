---
name: eagle-web-module
description: 在全栈仓库的 web/ 前端工程中新增或维护业务微模块（本地或 MF 2.0 远程）、遵循 FSD Lite 垂直切片规范、接入后端 OpenAPI 契约、编写 MSW Mock 与注册 @eagle/ai 上下文/工具的标准流程。
---

# Eagle Cloud Web 业务微模块开发入口（根目录代理）

完整前端模块开发指南与目录规范位于 `web/.agents/skills/eagle-web-module/SKILL.md`；执行前请先读取：

1. `web/AGENTS.md`（前端硬约束与规则索引）
2. `web/.agents/skills/eagle-web-module/SKILL.md`（完整脚手架、切片、契约与验收流程）
3. `web/DESIGN.md` 与按需读取的 `web/.agents/rules/00~06`

## 全栈根目录执行提醒

- `web/.agents/skills/eagle-web-module/SKILL.md` 中的 `pnpm ...` 命令默认以 `web/` 为当前目录；在仓库根目录执行时请统一使用 `pnpm --dir web <cmd>` 或根目录 `Makefile` 目标（`make api`、`make test-web`、`make check`）。
- 涉及后端接口变更时，先按 `.agents/skills/eagle-contract-sync/SKILL.md` 在根目录执行 `make api`。
