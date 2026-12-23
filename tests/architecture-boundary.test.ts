import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createEagleMfShared } from '@eagle/config/rsbuild-preset';
import { describe, expect, it } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

interface PackageJsonShape {
  name?: string;
  private?: boolean;
  sideEffects?: boolean | string[];
  dependencies?: Record<string, string>;
  devDependencies?: Record<string, string>;
  peerDependencies?: Record<string, string>;
}

function listWorkspaceDirs(category: 'apps' | 'modules' | 'packages'): string[] {
  const dir = path.join(rootDir, category);
  if (!fs.existsSync(dir)) {
    return [];
  }
  return fs
    .readdirSync(dir, { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => path.join(dir, entry.name));
}

function collectSourceFiles(dir: string): string[] {
  if (!fs.existsSync(dir)) {
    return [];
  }
  const results: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (['node_modules', 'dist', '@mf-types', '.rsbuild'].includes(entry.name)) {
      continue;
    }
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectSourceFiles(full));
    } else if (/\.(ts|tsx|js|jsx|mjs)$/.test(entry.name)) {
      results.push(full);
    }
  }
  return results;
}

function extractImports(code: string): string[] {
  const matches: string[] = [];
  // 匹配静态 import/export ... from '...'、副作用 import '...' 以及动态 import('...')
  const regex = /(?:(?:from|import)\s*['"]([^'"]+)['"]|import\(\s*['"]([^'"]+)['"]\s*\))/g;
  let match = regex.exec(code);
  while (match) {
    const spec = match[1] ?? match[2];
    if (spec) {
      matches.push(spec);
    }
    match = regex.exec(code);
  }
  return matches;
}

function readPackageJson(pkgDir: string): PackageJsonShape {
  const pkgJsonPath = path.join(pkgDir, 'package.json');
  if (!fs.existsSync(pkgJsonPath)) {
    return {};
  }
  return JSON.parse(fs.readFileSync(pkgJsonPath, 'utf8')) as PackageJsonShape;
}

function readPackageDeps(pkgDir: string): string[] {
  const pkg = readPackageJson(pkgDir);
  return [
    ...Object.keys(pkg.dependencies ?? {}),
    ...Object.keys(pkg.devDependencies ?? {}),
    ...Object.keys(pkg.peerDependencies ?? {}),
  ];
}

function parseWorkspaceCatalog(): Record<string, string> {
  const yaml = fs.readFileSync(path.join(rootDir, 'pnpm-workspace.yaml'), 'utf8');
  const catalogIndex = yaml.indexOf('\ncatalog:');
  if (catalogIndex === -1) {
    return {};
  }
  const catalog: Record<string, string> = {};
  const lines = yaml.slice(catalogIndex + '\ncatalog:'.length).split('\n');
  for (const rawLine of lines) {
    if (rawLine.trim() === '' || rawLine.trim().startsWith('#')) {
      continue;
    }
    if (!rawLine.startsWith('  ')) {
      break;
    }
    const match = rawLine.match(/^\s+['"]?([^'":]+)['"]?\s*:\s*['"]?([^'"]+)['"]?\s*$/);
    if (match?.[1] && match[2]) {
      catalog[match[1].trim()] = match[2].trim();
    }
  }
  return catalog;
}

function extractMajor(range: string): number | null {
  const match = range.match(/(\d+)\./);
  return match?.[1] ? Number(match[1]) : null;
}

describe('Eagle Web Architecture Boundaries (Frontend Modulith Guard)', () => {
  const appPkgNames = new Set(
    listWorkspaceDirs('apps')
      .map((dir) => readPackageJson(dir).name)
      .filter((name): name is string => Boolean(name)),
  );

  it('forbids any business module from importing another business module or any app', () => {
    const violations: string[] = [];
    for (const modDir of listWorkspaceDirs('modules')) {
      const modName = path.basename(modDir);
      const selfPkg = readPackageJson(modDir).name ?? `@eagle/module-${modName}`;

      for (const dep of readPackageDeps(modDir)) {
        if (dep.startsWith('@eagle/module-') && dep !== selfPkg) {
          violations.push(`${modName}/package.json depends on forbidden sibling module "${dep}"`);
        }
        if (appPkgNames.has(dep)) {
          violations.push(`${modName}/package.json must not depend on app "${dep}"`);
        }
      }

      for (const file of collectSourceFiles(path.join(modDir, 'src'))) {
        const code = fs.readFileSync(file, 'utf8');
        for (const spec of extractImports(code)) {
          if (spec.startsWith('@eagle/module-') && !spec.startsWith(selfPkg)) {
            violations.push(`${path.relative(rootDir, file)} imports sibling module "${spec}"`);
          }
          if (
            spec.includes('../modules/') ||
            spec.includes('../apps/') ||
            [...appPkgNames].some((appPkg) => spec === appPkg || spec.startsWith(`${appPkg}/`))
          ) {
            violations.push(`${path.relative(rootDir, file)} violates boundary via "${spec}"`);
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });

  it('forbids deployable apps/* from depending on or importing sibling apps/*', () => {
    const violations: string[] = [];
    for (const appDir of listWorkspaceDirs('apps')) {
      const appName = path.basename(appDir);
      const selfPkg = readPackageJson(appDir).name ?? `@eagle/${appName}`;

      for (const dep of readPackageDeps(appDir)) {
        if (appPkgNames.has(dep) && dep !== selfPkg) {
          violations.push(`apps/${appName}/package.json must not depend on sibling app "${dep}"`);
        }
      }

      for (const file of collectSourceFiles(path.join(appDir, 'src'))) {
        const code = fs.readFileSync(file, 'utf8');
        for (const spec of extractImports(code)) {
          const forbiddenApp = [...appPkgNames].find(
            (appPkg) => appPkg !== selfPkg && (spec === appPkg || spec.startsWith(`${appPkg}/`)),
          );
          if (forbiddenApp || spec.includes('../apps/')) {
            violations.push(
              `${path.relative(rootDir, file)} must not import sibling app "${spec}"`,
            );
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });

  it('forbids shared packages/* from depending on modules/* or apps/*', () => {
    const violations: string[] = [];
    for (const pkgDir of listWorkspaceDirs('packages')) {
      const pkgName = path.basename(pkgDir);
      for (const dep of readPackageDeps(pkgDir)) {
        if (dep.startsWith('@eagle/module-') || appPkgNames.has(dep)) {
          violations.push(`packages/${pkgName} must not depend upward on "${dep}"`);
        }
      }

      for (const file of collectSourceFiles(path.join(pkgDir, 'src'))) {
        const code = fs.readFileSync(file, 'utf8');
        for (const spec of extractImports(code)) {
          const upwardApp = [...appPkgNames].find(
            (appPkg) => spec === appPkg || spec.startsWith(`${appPkg}/`),
          );
          if (spec.startsWith('@eagle/module-') || upwardApp) {
            violations.push(`${path.relative(rootDir, file)} imports upward layer "${spec}"`);
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });

  it('keeps @eagle/core pure without upward dependencies on @eagle/ui, @eagle/ai, @eagle/api-sdk, or @eagle/mocks', () => {
    const coreDir = path.join(rootDir, 'packages/core');
    const deps = readPackageDeps(coreDir);
    expect(deps).not.toContain('@eagle/ui');
    expect(deps).not.toContain('@eagle/ai');
    expect(deps).not.toContain('@eagle/api-sdk');
    expect(deps).not.toContain('@eagle/mocks');
  });

  it('keeps @eagle/mocks private and avoids unpinned "latest" dependency ranges across all packages', () => {
    const mocksPkg = readPackageJson(path.join(rootDir, 'packages/mocks'));
    expect(mocksPkg.private).toBe(true);

    const allDirs = [
      rootDir,
      ...listWorkspaceDirs('apps'),
      ...listWorkspaceDirs('modules'),
      ...listWorkspaceDirs('packages'),
    ];

    const violations: string[] = [];
    for (const dir of allDirs) {
      const pkg = readPackageJson(dir);
      const label = path.relative(rootDir, dir) || 'root';
      for (const field of ['dependencies', 'devDependencies', 'peerDependencies'] as const) {
        const deps = pkg[field] ?? {};
        for (const [depName, depVer] of Object.entries(deps)) {
          if (depVer === 'latest' || depVer === '*') {
            violations.push(
              `${label}/package.json (${field}) uses unpinned "${depName}": "${depVer}"`,
            );
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });

  it('registers all core singleton packages in MF 2.0 shared preset and aligns requiredVersion with workspace catalog', () => {
    const shared = createEagleMfShared(false);
    for (const pkg of [
      '@eagle/core',
      '@eagle/ui',
      '@eagle/ai',
      '@eagle/api-sdk',
      'i18next',
      'react-i18next',
    ]) {
      expect(shared[pkg]?.singleton).toBe(true);
    }

    const catalog = parseWorkspaceCatalog();
    const mismatches: string[] = [];
    for (const [pkgName, cfg] of Object.entries(shared)) {
      if (typeof cfg.requiredVersion !== 'string') {
        continue;
      }
      const catalogRange = catalog[pkgName];
      if (!catalogRange) {
        mismatches.push(`MF shared "${pkgName}" is missing from pnpm-workspace.yaml catalog`);
        continue;
      }
      const mfMajor = extractMajor(cfg.requiredVersion);
      const catalogMajor = extractMajor(catalogRange);
      if (mfMajor !== null && catalogMajor !== null && mfMajor !== catalogMajor) {
        mismatches.push(
          `MF shared "${pkgName}" requiredVersion "${cfg.requiredVersion}" mismatches catalog "${catalogRange}"`,
        );
      }
    }

    expect(mismatches).toEqual([]);
  });

  it('enforces FSD Lite slice isolation and keeps optional domain.ts files free of UI framework imports', () => {
    const violations: string[] = [];
    const uiForbiddenPackages = new Set(['react', 'react-dom', 'antd', '@eagle/ui']);

    const featureRoots = [...listWorkspaceDirs('modules'), ...listWorkspaceDirs('apps')].map(
      (dir) => path.join(dir, 'src/features'),
    );

    for (const featuresDir of featureRoots) {
      if (!fs.existsSync(featuresDir)) {
        continue;
      }
      const slices = fs
        .readdirSync(featuresDir, { withFileTypes: true })
        .filter((entry) => entry.isDirectory())
        .map((entry) => entry.name);

      for (const slice of slices) {
        const sliceDir = path.join(featuresDir, slice);
        for (const file of collectSourceFiles(sliceDir)) {
          const code = fs.readFileSync(file, 'utf8');
          const relFile = path.relative(rootDir, file);
          const isDomainFile =
            path.basename(file) === 'domain.ts' || file.includes(`${path.sep}domain${path.sep}`);

          for (const spec of extractImports(code)) {
            if (spec.startsWith('.')) {
              const resolved = path.resolve(path.dirname(file), spec);
              const relFromFeatures = path.relative(featuresDir, resolved);
              const targetSlice = relFromFeatures.split(path.sep)[0];
              if (
                targetSlice &&
                targetSlice !== '..' &&
                targetSlice !== slice &&
                slices.includes(targetSlice)
              ) {
                violations.push(
                  `${relFile} imports sibling feature slice "${targetSlice}" directly via "${spec}" (lift shared code to src/shared/)`,
                );
              }
            }

            if (isDomainFile) {
              const forbiddenUi = [...uiForbiddenPackages].find(
                (pkg) => spec === pkg || spec.startsWith(`${pkg}/`),
              );
              if (forbiddenUi) {
                violations.push(
                  `${relFile} is a pure domain module and must not import UI package "${spec}"`,
                );
              }
            }
          }
        }
      }
    }

    expect(violations).toEqual([]);
  });
});
