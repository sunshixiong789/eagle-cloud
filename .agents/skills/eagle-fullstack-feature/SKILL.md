---
name: eagle-fullstack-feature
description: 在 Eagle Cloud 开发或排查涉及 Java 服务、网关与 React 页面的一项业务行为时使用。负责定位模块、协调契约、联调及验收。
---

# 全栈业务任务

1. 在仓库根明确用户角色、操作、可见结果、失败和越权场景。查根与目标目录的 AGENTS.md。按需读 `web/contracts/API_INDEX.md` 中对应域、Controller、已有 SDK 和页面调用，记录真实路由与网关前缀。后端服务与 UI 切片不必一一对应。
2. 沿相邻实现完成聚合、用例、适配器、接口和必要迁移。检查租户隔离、审计、幂等和兼容性。后端必须独立授权。补正常、失败和无权限测试；不调整无关领域。
3. 接口变化按同级 `eagle-contract-sync/SKILL.md` 同步，核对客户端调用与分页、授权、错误语义。保持老版本客户端可独立部署。
4. 在 `web/` 按 `.agents/skills/eagle-web-module/SKILL.md` 和 `.agents/rules/06-feature-dod-checklist.md` 实现页面。检查路由、按钮权限、查询缓存隔离、加载/空/异常状态、双语及表单校验。补 MSW 和切片交互测试。
5. 根目录运行 `make check`；关键流程执行 `make test-e2e`。按 `docs/fullstack.md` 启动隔离后端，执行 `make test-live` 及本次功能的真实验收。报告通过数、跳过项和未覆盖风险。遵守根目录的提交规则，不推送。
