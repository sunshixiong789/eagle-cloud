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
