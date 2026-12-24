# 前后端契约治理与 AI 编程最佳实践

本底座将 `eagle-cloud` 后端与 `eagle-cloud-web` 前端的接口契约建成了 **「离线单一真源 → 单向代码派生 → 结构化机器元数据 → 编译器/测试门禁」** 的全闭环，专为人类协作与 AI 辅助编程（低幻觉、少上下文消耗、靠编译器自动纠错）设计。

---

## 一、端到端契约流转全景

```mermaid
flowchart LR
  Java["eagle-cloud 后端<br/>Controller / Java Record DTO / ErrorCode"]
  Starter["eagle-openapi-starter<br/>x-eagle-* 扩展 + JSpecify 空安全映射"]
  Snap["后端离线快照<br/>docs/contracts/openapi/*.json"]
  Gen["前端 pnpm gen:api<br/>(--from-backend / 本地 / --from-gateway)"]
  DTS["generated/{auth,system}.d.ts<br/>+ error-codes.ts"]
  Index["低 Token AI 导航<br/>contracts/API_INDEX.md + domains/*.md"]
  Pkg["可发布静态契约包<br/>@eagle/contracts"]
  Guard["全量防漂移门禁<br/>typecheck + Zod 契约锁 + MSW OpenAPI 校验"]

  Java --> Starter --> Snap --> Gen
  Gen --> DTS --> Guard
  Gen --> Index
  Gen --> Pkg
```

---

## 二、后端侧：如何维护对外契约（`eagle-cloud`）

### 1. 自动导出的机器可读 OpenAPI 元数据

后端引入 `eagle-openapi-starter` 后，无需额外配置即可在 OpenAPI 3.1 文档中自动生成以下面向前端与 AI 的结构化信息：

| 扩展 / 特性             | 来源                                                 | 作用                                                                                                    |
| ----------------------- | ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| `x-eagle-auth`          | `@PreAuthorize` + 默认认证基线                       | 结构化输出 `{ public, authenticated, roles, platformAdmin, selfAllowed, expression }`                   |
| `x-eagle-idempotent`    | `@Idempotent` 或 `@RequestHeader("Idempotency-Key")` | 明确告知调用方幂等模式与请求头名，AI 不会漏传 `idempotencyKey: true`                                    |
| `x-eagle-pagination`    | `Pageable` 参数或 `Page`/`StablePage` 返回值         | 标注 `spring-page` + `zeroBased: true`，提醒走 `toSpringPageQuery`                                      |
| `x-eagle-errors`        | `@ApiResponse` 描述中的 `ERROR_NAME(12345)`          | 提取业务错误码数组，配合全局 `error-codes.json` 消除魔法数字                                            |
| `x-eagle-risk`          | HTTP 方法（GET / POST / PUT / PATCH / DELETE）       | 标注 `read` / `write` / `destructive`，直接支撑 `@eagle/ai` 工具风险分级                                |
| **JSpecify 空安全映射** | `@NullMarked` + `@Nullable` + Bean Validation        | 响应 DTO 非空字段自动标 `required`，`@Nullable` 标 `["<type>", "null"]`；请求 DTO 仅约束/基本类型标必填 |
| **稳定 `operationId`**  | 重载方法路径归一化                                   | 消除依赖 JVM 反射顺序的 `_1`/`_2` 后缀，确保快照 Diff 100% 确定                                         |

### 2. 后端变更后的标准同步命令（100% 离线，无需 DB/Redis/网关）

修改任何对外 Controller、DTO 或 `ErrorCode` 后，在 `eagle-cloud` 仓库执行：

```bash
# 离线导出 auth.openapi.json、system.openapi.json 与合并后的 error-codes.json
./gradlew updateOpenApiContracts

# 运行离线契约漂移测试（已纳入默认 ./gradlew test）
./gradlew :eagle-services:eagle-auth-service:test --tests "*OpenApiContractSnapshotTest" \
          :eagle-services:eagle-system-service:test --tests "*OpenApiContractSnapshotTest"
```

---

## 三、前端侧：契约同步与 4 件套开发规范

### 1. 三种同步模式

```bash
# 1. 本地开发：从相邻 ../eagle-cloud 仓库同步最新离线快照并生成全部产物
pnpm gen:api --from-backend

# 2. 离线/CI 模式：直接基于前端仓已提交的 contracts/openapi/*.json 重新生成
pnpm gen:api

# 3. 联调兜底：与运行中的网关 /v3/api-docs/{auth,system} 实时比对或同步
PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm gen:api --from-gateway

# 4. 漂移门禁（CI 必跑，任何产物过期会直接非 0 退出）
pnpm gen:api --check
```

### 2. 开发 4 件套（零手写 DTO、全编译期防呆）

#### ① DTO 全部从 OpenAPI 派生（禁止手写后端 `interface`）

```ts
import type { SystemSchemas } from '@eagle/api-sdk';

export type UserResponse = SystemSchemas['UserResponse'];
export type UpdateUserRequest = SystemSchemas['UpdateUserRequest'];
```

#### ② 使用强类型 OpenAPI 契约客户端

```ts
import { authContractClient, systemContractClient } from '@eagle/api-sdk';

// 路径模板、path/query/body 参数与返回值类型全部受 OpenAPI 契约编译期约束
const me = await systemContractClient.get('/users/me');
const roles = await systemContractClient.get('/users/{id}/roles', {
  path: { id: me.id },
});
await authContractClient.patch('/accounts/{accountId}/freeze', {
  path: { accountId: me.accountId },
  body: { reason: 'ADMIN', remark: '合规冻结' },
});
```

#### ③ 表单校验接入 Zod 契约锁（`createContractZodRules`）

```ts
import type { CreateRoleRequest } from '@eagle/api-sdk';
import { z } from '@eagle/core';
import { createContractZodRules } from '@eagle/ui';

// 若后端重命名 roleCode 或修改 sortOrder 类型，pnpm typecheck 会立刻在此报错
const roleFormRules = createContractZodRules<CreateRoleRequest>()({
  roleName: z.string().min(2, '角色名称至少 2 个字符').max(64),
  roleCode: z.string().min(2, '角色标识至少 2 个字符').max(64),
  sortOrder: z.number().int().min(0, '排序值不能为负数'),
});
```

#### ④ 错误码常量化 + MSW OpenAPI 3.1 Schema 自动化校验

- 禁止硬编码 `40010`、`20020`、`17002` 等数字，统一使用 `EAGLE_ERROR_CODE.RECOVERY_EXHAUSTED`、`EAGLE_ERROR_CODE.ROLE_IN_USE`、`EAGLE_ERROR_CODE.TENANT_HEADER_MISMATCH` 及 `findEagleErrorMeta(err.errorCode)`。
- 新增或修改 MSW Mock Handler 时，返回体必须标注派生 DTO 类型（如 `HttpResponse.json<UserResponse>(...)`），并在 [tests/openapi-contract.test.ts](../tests/openapi-contract.test.ts) 中加入该接口的 OpenAPI 3.1 Schema 校验，彻底避免「Mock 过时但单测全绿」。

---

## 四、给 AI 编程工具下发任务的最佳姿势

本仓库已为 AI 编码工具准备了**低 Token 契约导航层**，避免让 AI 直接读取数千行的原始 `openapi.json`：

1. **先读导航索引**：让 AI 先读 [contracts/API_INDEX.md](../contracts/API_INDEX.md)（仅约 35 行），快速定位目标业务域文档（例如 [contracts/domains/system-users.md](../contracts/domains/system-users.md)）。
2. **按需查精确字段**：从域文档拿到 Schema 名称后，按需读取 `packages/api-sdk/src/generated/{auth,system}.d.ts` 中对应的 `components["schemas"]["..."]`。
3. **利用编译器做反馈闭环**：当后端改动接口后，依次执行：

   ```bash
   # 后端同步契约快照
   cd ../eagle-cloud && ./gradlew updateOpenApiContracts
   # 前端拉取快照并让 TypeScript + MSW OpenAPI 校验直接标出所有受影响文件
   cd ../eagle-cloud-web && pnpm gen:api --from-backend && pnpm check
   ```

   AI 只需沿着 `pnpm typecheck` 与 `tests/openapi-contract.test.ts` 给出的精确报错位置修复，即可实现零幻觉、零遗漏的端到端重构。
