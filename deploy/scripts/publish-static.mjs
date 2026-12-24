#!/usr/bin/env node
/**
 * 极简静态产物发布计划与同步脚本（面向 CDN / MinIO / S3 兼容对象存储）：
 * - 对 index.html / env-config.js / mf-manifest.json / remotes.json 强制设置 no-cache
 * - 对 /static/** 内容哈希文件设置 public, max-age=31536000, immutable
 *
 * 用法示例：
 *   node deploy/scripts/publish-static.mjs --dir=apps/shell/dist --target=s3://eagle-web/shell --dry-run
 */

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

function parseArgs(argv) {
  const result = {};
  for (const arg of argv) {
    if (!arg.startsWith('--')) continue;
    const idx = arg.indexOf('=');
    if (idx === -1) {
      result[arg.slice(2)] = 'true';
    } else {
      result[arg.slice(2, idx)] = arg.slice(idx + 1);
    }
  }
  return result;
}

const NO_CACHE_FILES = new Set([
  'index.html',
  'theme-init.js',
  'env-config.js',
  'mf-manifest.json',
  'mf-stats.json',
  'remotes.json',
]);

function walkFiles(dir, baseDir = dir) {
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  const files = [];
  for (const entry of entries) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      files.push(...walkFiles(full, baseDir));
    } else {
      const rel = path.relative(baseDir, full).replace(/\\/g, '/');
      files.push({ full, rel });
    }
  }
  return files;
}

function resolveCacheControl(relPath) {
  if (NO_CACHE_FILES.has(relPath)) {
    return 'no-store, no-cache, must-revalidate';
  }
  if (relPath.startsWith('static/')) {
    return 'public, max-age=31536000, immutable';
  }
  return 'public, max-age=300';
}

const args = parseArgs(process.argv.slice(2));
const distDir = path.resolve(rootDir, args.dir || 'apps/shell/dist');
const target = args.target;
const endpointUrl = args.endpoint;
const dryRun = args['dry-run'] === 'true' || !target;

if (!fs.existsSync(distDir)) {
  console.error(`❌ 构建产物目录不存在：${distDir}，请先执行 pnpm build`);
  process.exit(1);
}

const files = walkFiles(distDir);
const immutableFiles = files.filter((f) => resolveCacheControl(f.rel).includes('immutable'));
const noCacheFiles = files.filter((f) => NO_CACHE_FILES.has(f.rel));

console.log(
  `📦 静态产物清单：共 ${files.length} 个文件（长缓存 ${immutableFiles.length}，禁缓存 ${noCacheFiles.length}）`,
);

if (dryRun) {
  for (const file of files) {
    console.log(`  [DRY-RUN] ${file.rel}  ->  Cache-Control: ${resolveCacheControl(file.rel)}`);
  }
  if (!target) {
    console.log(
      '\n提示：传入 --target=s3://<bucket>/<prefix> [--endpoint=http://minio:9000] 可通过 aws cli 实际推送。',
    );
  }
  process.exit(0);
}

for (const file of files) {
  const cacheControl = resolveCacheControl(file.rel);
  const dest = `${target.replace(/\/$/, '')}/${file.rel}`;
  const cliArgs = ['s3', 'cp', file.full, dest, '--cache-control', cacheControl];
  if (endpointUrl) {
    cliArgs.push('--endpoint-url', endpointUrl);
  }
  console.log(`⬆️  ${file.rel} -> ${dest} (${cacheControl})`);
  execFileSync('aws', cliArgs, { stdio: 'inherit' });
}

console.log('✅ 静态产物发布完成');
