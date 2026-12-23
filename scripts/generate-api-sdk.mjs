#!/usr/bin/env node
/**
 * 从运行中的 eagle-gateway-service 聚合 OpenAPI 文档一键生成 TypeScript 契约：
 * - /v3/api-docs/auth   -> packages/api-sdk/src/generated/auth.d.ts
 * - /v3/api-docs/system -> packages/api-sdk/src/generated/system.d.ts
 *
 * 用法：
 *   PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm gen:api
 *   PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm gen:api --check   # CI 契约漂移门禁
 */

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const outDir = path.join(rootDir, 'packages/api-sdk/src/generated');
const gatewayUrl = (process.env.PUBLIC_GATEWAY_URL || 'http://localhost:8080').replace(/\/$/, '');
const checkOnly = process.argv.includes('--check');

const targets = [
  { name: 'auth', url: `${gatewayUrl}/v3/api-docs/auth` },
  { name: 'system', url: `${gatewayUrl}/v3/api-docs/system` },
];

fs.mkdirSync(outDir, { recursive: true });

let drifted = false;

for (const target of targets) {
  const outFile = path.join(outDir, `${target.name}.d.ts`);
  const tmpFile = checkOnly ? path.join(os.tmpdir(), `eagle-openapi-${target.name}.d.ts`) : outFile;

  console.log(
    `${checkOnly ? '正在比对' : '正在拉取'} ${target.url} -> ${path.relative(rootDir, outFile)}`,
  );

  try {
    execFileSync('npx', ['openapi-typescript', target.url, '-o', tmpFile], {
      stdio: 'inherit',
      cwd: rootDir,
    });

    if (checkOnly) {
      const existing = fs.existsSync(outFile) ? fs.readFileSync(outFile, 'utf8') : '';
      const generated = fs.readFileSync(tmpFile, 'utf8');
      fs.rmSync(tmpFile, { force: true });

      if (existing !== generated) {
        console.error(
          `❌ 检测到 OpenAPI 契约漂移：${path.relative(rootDir, outFile)} 与运行中网关不一致，请执行 pnpm gen:api 更新。`,
        );
        drifted = true;
      }
    }
  } catch {
    console.error(
      `❌ 生成 ${target.name} OpenAPI 类型失败。请确认 eagle-gateway-service 已在 ${gatewayUrl} 启动且 springdoc.api-docs.enabled=true。`,
    );
    process.exitCode = 1;
    break;
  }
}

if (drifted) {
  process.exitCode = 1;
}
