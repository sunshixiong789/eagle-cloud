#!/usr/bin/env node
/**
 * 将 web/contracts/ 下的前端唯一离线 OpenAPI 快照与 API_INDEX.md
 * 在 @eagle/contracts 构建发包阶段暂存到包目录，避免 Git 仓库内维护双份副本。
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const pkgDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const webRoot = path.resolve(pkgDir, '../..');
const outArg = process.argv.find((arg) => arg.startsWith('--out='));
const targetDir = outArg ? path.resolve(outArg.slice('--out='.length)) : pkgDir;

const assets = [
  ['contracts/openapi/auth.openapi.json', 'openapi/auth.openapi.json'],
  ['contracts/openapi/system.openapi.json', 'openapi/system.openapi.json'],
  ['contracts/openapi/error-codes.json', 'openapi/error-codes.json'],
  ['contracts/API_INDEX.md', 'API_INDEX.md'],
];

for (const [srcRel, dstRel] of assets) {
  const srcPath = path.join(webRoot, srcRel);
  if (!fs.existsSync(srcPath)) {
    console.error(`❌ 缺少契约源文件：${srcPath}`);
    process.exit(1);
  }
  const dstPath = path.join(targetDir, dstRel);
  fs.mkdirSync(path.dirname(dstPath), { recursive: true });
  fs.copyFileSync(srcPath, dstPath);
}
