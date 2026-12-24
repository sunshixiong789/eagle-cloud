#!/usr/bin/env node
/**
 * Eagle Cloud Web 整仓项目模板导出器（镜像后端 `./gradlew exportProjectTemplate`）：
 * 支持将当前前端底座一键派生为干净的下游业务项目仓库（如 easy-mind-web）。
 *
 * 用法示例：
 *   1. 混合模式（推荐：下游仓直接消费私服 npm `@eagle/*` 底座包）：
 *      pnpm export:template --name=easy-mind-web --title="Easy Mind 中台" --target=../easy-mind-web --consume=registry --eagle-version=^0.1.0
 *
 *   2. 源码全量模式（将底座包一并复制到下游 Monorepo）：
 *      pnpm export:template --name=easy-mind-web --title="Easy Mind 中台" --target=../easy-mind-web --consume=workspace
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function parseArgs(argv) {
  const args = {};
  for (const item of argv) {
    if (!item.startsWith('--')) continue;
    const eq = item.indexOf('=');
    if (eq === -1) {
      args[item.slice(2)] = 'true';
    } else {
      args[item.slice(2, eq)] = item.slice(eq + 1);
    }
  }
  return args;
}

const SKIP_DIRS = new Set([
  'node_modules',
  'dist',
  '.git',
  '.turbo',
  '.idea',
  '@mf-types',
  'playwright-report',
  'test-results',
]);

function copyTree(src, dest) {
  if (!fs.existsSync(src)) {
    return;
  }
  const stat = fs.statSync(src);
  if (stat.isFile()) {
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(src, dest);
    return;
  }
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    if (SKIP_DIRS.has(entry.name) || entry.name === '.env') {
      continue;
    }
    copyTree(path.join(src, entry.name), path.join(dest, entry.name));
  }
}

function rewriteEagleDeps(pkgJsonPath, eagleVersion) {
  if (!fs.existsSync(pkgJsonPath)) {
    return;
  }
  const pkg = JSON.parse(fs.readFileSync(pkgJsonPath, 'utf8'));
  for (const field of ['dependencies', 'devDependencies', 'peerDependencies']) {
    const map = pkg[field];
    if (!map) continue;
    for (const [depName, depVer] of Object.entries(map)) {
      if (
        depVer === 'workspace:*' &&
        [
          '@eagle/core',
          '@eagle/ui',
          '@eagle/ai',
          '@eagle/api-sdk',
          '@eagle/contracts',
          '@eagle/config',
        ].includes(depName)
      ) {
        map[depName] = eagleVersion;
      }
    }
  }
  fs.writeFileSync(pkgJsonPath, `${JSON.stringify(pkg, null, 2)}\n`, 'utf8');
}

const args = parseArgs(process.argv.slice(2));
const projectName = args.name?.trim();
const title = args.title?.trim() || projectName;
const targetArg = args.target?.trim();
const consume = args.consume === 'registry' ? 'registry' : 'workspace';
const eagleVersion = args['eagle-version']?.trim() || '^0.1.0';
const overwrite = args.overwrite === 'true';

if (!projectName || !/^[a-z][a-z0-9-]*$/.test(projectName)) {
  console.error(
    '❌ 请提供合法的 kebab-case 项目名，例如：--name=easy-mind-web --target=../easy-mind-web',
  );
  process.exit(1);
}

if (!targetArg) {
  console.error('❌ 请提供导出目标目录，例如：--target=../easy-mind-web');
  process.exit(1);
}

const targetDir = path.resolve(rootDir, targetArg);
if (fs.existsSync(targetDir)) {
  if (!overwrite) {
    console.error(`❌ 目标目录已存在：${targetDir}（如需覆盖请追加 --overwrite）`);
    process.exit(1);
  }
  fs.rmSync(targetDir, { recursive: true, force: true });
}

fs.mkdirSync(targetDir, { recursive: true });

const baseFiles = [
  '.dockerignore',
  '.env.example',
  '.gitignore',
  '.npmrc',
  'AGENTS.md',
  'DESIGN.md',
  'README.md',
  'biome.json',
  'package.json',
  'playwright.config.ts',
  'pnpm-workspace.yaml',
  'tsconfig.base.json',
  'tsconfig.json',
  'turbo.json',
  'vitest.config.ts',
];

for (const rel of baseFiles) {
  copyTree(path.join(rootDir, rel), path.join(targetDir, rel));
}

const baseDirs = [
  '.agents',
  '.github',
  '.githooks',
  'apps/shell',
  'contracts',
  'deploy',
  'docs',
  'e2e',
  'modules/system',
  'scripts',
  'tests',
];
if (consume === 'workspace') {
  baseDirs.push('packages', 'apps/ops-remote');
} else {
  baseDirs.push('packages/mocks');
}

for (const rel of baseDirs) {
  copyTree(path.join(rootDir, rel), path.join(targetDir, rel));
}

// 改写根 package.json 名称与描述
const rootPkgPath = path.join(targetDir, 'package.json');
const rootPkg = JSON.parse(fs.readFileSync(rootPkgPath, 'utf8'));
rootPkg.name = projectName;
rootPkg.description = `${title} · 基于 Eagle Cloud Web 前端底座派生`;
fs.writeFileSync(rootPkgPath, `${JSON.stringify(rootPkg, null, 2)}\n`, 'utf8');

// 改写页面标题
const indexHtmlPath = path.join(targetDir, 'apps/shell/index.html');
if (fs.existsSync(indexHtmlPath)) {
  const html = fs
    .readFileSync(indexHtmlPath, 'utf8')
    .replace(/<title>.*<\/title>/, `<title>${title}</title>`);
  fs.writeFileSync(indexHtmlPath, html, 'utf8');
}

// registry 模式下将底座包引用改写为私服 npm 版本号，同时保留 pnpm catalog 统一版本表
if (consume === 'registry') {
  rewriteEagleDeps(path.join(targetDir, 'apps/shell/package.json'), eagleVersion);
  rewriteEagleDeps(path.join(targetDir, 'modules/system/package.json'), eagleVersion);
  rewriteEagleDeps(path.join(targetDir, 'packages/mocks/package.json'), eagleVersion);
  const workspaceYamlPath = path.join(targetDir, 'pnpm-workspace.yaml');
  const workspaceYaml = fs.readFileSync(workspaceYamlPath, 'utf8');
  const catalogStart = workspaceYaml.indexOf('\ncatalog:');
  const catalogSection = catalogStart === -1 ? '' : workspaceYaml.slice(catalogStart);
  fs.writeFileSync(
    workspaceYamlPath,
    `packages:\n  - "apps/*"\n  - "modules/*"\n  - "packages/mocks"\n${catalogSection}`,
    'utf8',
  );
}

console.log(`✅ 已导出前端业务项目模板：${targetDir}`);
console.log(`   - 项目名：${projectName} (${title})`);
console.log(
  `   - 底座消费模式：${consume === 'registry' ? `私服 npm (${eagleVersion})` : 'Monorepo workspace:*'}`,
);
console.log('\n下一步：');
console.log(`  cd ${targetDir} && pnpm install && pnpm check`);
