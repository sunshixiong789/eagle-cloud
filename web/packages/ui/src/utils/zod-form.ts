import type { RuleObject } from 'antd/es/form';

/**
 * 与 Zod v4 `safeParse` 兼容的结构化接口，避免 @eagle/ui 强绑定特定 Zod 版本。
 */
export interface ZodSchemaLike<T = unknown> {
  safeParse: (
    data: unknown,
  ) =>
    | { success: true; data: T }
    | { success: false; error: { issues: Array<{ message: string; path?: PropertyKey[] }> } };
}

/**
 * 将任意 Zod v4 单字段 Schema 桥接为 Ant Design v6 `Form.Item` 的校验 Rule。
 * 示例：`<Form.Item name="email" rules={[createZodRule(z.email('请输入有效邮箱'))]}>`
 */
export function createZodRule(schema: ZodSchemaLike): RuleObject {
  return {
    validator: async (_rule, value) => {
      const result = schema.safeParse(value);
      if (result.success) {
        return;
      }
      // AntD 未填写字段默认传入 undefined；对必填字符串 Schema 优先复用空串触发的中文业务提示，
      // 避免把 Zod 原始英文类型错误（"Invalid input: expected string, received undefined"）直接暴露给用户。
      if (value === undefined) {
        const emptyResult = schema.safeParse('');
        if (!emptyResult.success) {
          const emptyMsg = emptyResult.error.issues[0]?.message;
          if (emptyMsg && !emptyMsg.startsWith('Invalid input')) {
            throw new Error(emptyMsg);
          }
        }
        const rawMsg = result.error.issues[0]?.message;
        throw new Error(rawMsg && !rawMsg.startsWith('Invalid input') ? rawMsg : '此项为必填项');
      }
      const firstMessage = result.error.issues[0]?.message ?? '输入格式不正确';
      throw new Error(firstMessage);
    },
  };
}

/**
 * 将 Zod v4 `z.object({ ... })` 批量转换为各字段对应的 AntD Form Rule 映射，
 * 确保 API 校验、表单校验与 @eagle/ai Tool 入参校验复用同一份 Schema。
 */
export function createZodFieldRules<TShape extends Record<string, ZodSchemaLike>>(
  shape: TShape,
): { [K in keyof TShape]: RuleObject[] } {
  const rules = {} as { [K in keyof TShape]: RuleObject[] };
  for (const key of Object.keys(shape) as Array<keyof TShape>) {
    const schema = shape[key];
    if (schema) {
      rules[key] = [createZodRule(schema)];
    }
  }
  return rules;
}

type ContractFieldShape<TContract> = {
  [K in keyof TContract]?: ZodSchemaLike<TContract[K]>;
};

/**
 * 面向 OpenAPI 请求 DTO 的 Zod 契约锁：
 * 字段键名与校验输出类型必须在编译期严格匹配后端契约 `TContract`，
 * 一旦后端重命名字段或修改类型，`pnpm typecheck` 会立刻在表单处报错。
 *
 * 示例：
 * ```ts
 * const rules = createContractZodRules<CreateRoleRequest>()({
 *   roleName: z.string().min(2),
 *   roleCode: z.string().min(2),
 *   sortOrder: z.number().int().min(0),
 * });
 * ```
 */
export function createContractZodRules<TContract extends object>() {
  return <TShape extends ContractFieldShape<TContract>>(
    shape: TShape,
  ): { [K in keyof TShape]: RuleObject[] } => {
    return createZodFieldRules(shape as Record<string, ZodSchemaLike>) as {
      [K in keyof TShape]: RuleObject[];
    };
  };
}
