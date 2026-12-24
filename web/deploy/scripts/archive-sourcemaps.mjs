#!/usr/bin/env node
/**
 * 生产构建 SourceMap 私有归档与公开产物剥离脚本：
 * - 配合 `EAGLE_GENERATE_SOURCEMAP=true`（hidden-source-map）使用
 * - 将 `dist/` 中的所有 `.map` 文件迁移至私有归档目录并输出 SHA-256 清单
 * - 保证最终部署到 Nginx / CDN 的静态目录中 0 个 `.map` 残留（防止公网暴露源码）
 *
 * 用法：
 *   node deploy/scripts/archive-sourcemaps.mjs --dir=apps/shell/dist --out=build/sourcemaps/shell --release=1.0.0
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

function parseArgs(argv) {
  const result = {};
  for (const arg of argv) {
    if (!arg.startsWith('--')) continue;
    const eq = arg.indexOf('=');
    if (eq === -1) {
      result[arg.slice(2)] = 'true';
    } else {
      result[arg.slice(2, eq)] = arg.slice(eq + 1);
    }
  }
  return result;
}

function collectMapFiles(dir, baseDir = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectMapFiles(full, baseDir));
    } else if (entry.name.endsWith('.map')) {
      results.push({
        full,
        rel: path.relative(baseDir, full).replace(/\\/g, '/'),
      });
    }
  }
  return results;
}

const args = parseArgs(process.argv.slice(2));
const distDir = path.resolve(rootDir, args.dir || 'apps/shell/dist');
const outDir = path.resolve(rootDir, args.out || 'build/sourcemaps/shell');
const release = args.release || process.env.PUBLIC_APP_RELEASE || 'dev';

if (!fs.existsSync(distDir)) {
  console.error(`❌ 构建产物目录不存在：${distDir}`);
  process.exit(1);
}

fs.rmSync(outDir, { recursive: true, force: true });
fs.mkdirSync(outDir, { recursive: true });

const maps = collectMapFiles(distDir);
const manifest = {
  release,
  archivedAt: new Date().toISOString(),
  sourceDir: path.relative(rootDir, distDir).replace(/\\/g, '/'),
  count: maps.length,
  files: [],
};

for (const item of maps) {
  const content = fs.readFileSync(item.full);
  const sha256 = crypto.createHash('sha256').update(content).digest('hex');
  const dest = path.join(outDir, item.rel);
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFileSync(dest, content);
  fs.rmSync(item.full, { force: true });
  manifest.files.push({
    path: item.rel,
    bytes: content.length,
    sha256,
  });
}

// 二次校验公开产物目录已彻底清除所有 .map 文件
const remaining = collectMapFiles(distDir);
if (remaining.length > 0) {
  console.error(`❌ 剥离失败，仍有 ${remaining.length} 个 .map 残留于 ${distDir}`);
  process.exit(1);
}

fs.writeFileSync(
  path.join(outDir, 'manifest.json'),
  `${JSON.stringify(manifest, null, 2)}\n`,
  'utf8',
);
console.log(
  `✅ 已归档 ${maps.length} 个 SourceMap 至 ${path.relative(rootDir, outDir)}（release=${release}），公开目录 0 残留。`,
);
