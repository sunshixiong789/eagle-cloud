# modules/system 模块级约束

- 本模块按 FSD Lite 垂直切片组织于 `src/features/<slice>/`，**禁止切片间直接相对路径互引**（跨 ≥2 个切片复用时提取至 `src/shared/`）。
- **页面体积门禁**：新增业务页须 `<= 450` 行（存量多标签页遵循 `tests/architecture-boundary.test.ts` 棘轮上限，只允许拆分缩小）；复杂表单与子表格应拆至当前切片 `schema.ts` / `components/`。
- **网络与错误红线**：严禁直接调用 `fetch()`，一律走 `@eagle/api-sdk`；业务错误码一律从 `@eagle/api-sdk` 引用 `EAGLE_ERROR_CODE`；写操作成功后须精准 `invalidateQueries`。
- **RBAC 与测试**：路由/菜单/`AuthGuard` 仅使用合法角色名（`super_admin` / `admin` / `operator` / `user` / `auditor`）；改动页面须同步在 `tests/slices/` 补充 `happy-dom` 交互测试。
