import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, describe, expect, it } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const scaffoldScript = path.join(rootDir, 'scripts/scaffold-module.mjs');

const tempDirs: string[] = [];

function createTempRoot(): string {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-scaffold-test-'));
  tempDirs.push(dir);
  return dir;
}

afterEach(() => {
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop();
    if (dir && fs.existsSync(dir)) {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  }
});

describe('Module Scaffold Generator (scripts/scaffold-module.mjs)', () => {
  it('scaffolds a local business module aligned with DESIGN.md and workspace catalog rules', () => {
    const tmpRoot = createTempRoot();
    execFileSync(
      'node',
      [scaffoldScript, '--name=order-center', '--title=订单中心', `--root=${tmpRoot}`],
      { stdio: 'pipe' },
    );

    const modDir = path.join(tmpRoot, 'modules/order-center');
    expect(fs.existsSync(path.join(modDir, 'package.json'))).toBe(true);
    expect(fs.existsSync(path.join(modDir, 'tsconfig.json'))).toBe(true);
    expect(fs.existsSync(path.join(modDir, 'src/index.ts'))).toBe(true);

    const pagePath = path.join(modDir, 'src/features/home/OrderCenterHomePage.tsx');
    expect(fs.existsSync(pagePath)).toBe(true);

    const pkg = JSON.parse(fs.readFileSync(path.join(modDir, 'package.json'), 'utf8')) as {
      name: string;
      dependencies: Record<string, string>;
      devDependencies: Record<string, string>;
    };
    expect(pkg.name).toBe('@eagle/module-order-center');
    expect(pkg.dependencies['@eagle/ui']).toBe('workspace:*');
    expect(pkg.devDependencies.antd).toBe('catalog:');

    const pageSource = fs.readFileSync(pagePath, 'utf8');
    expect(pageSource).toContain('PageContainer');
    expect(pageSource).toContain('FilterBar');
    expect(pageSource).toContain('StatusBadge');
    expect(pageSource).toContain('CopyableText');
    expect(pageSource).toContain('useTableQueryState');
  });

  it('scaffolds an isolated MF 2.0 remote micro-app with standalone preview and MSW worker', () => {
    const tmpRoot = createTempRoot();
    execFileSync(
      'node',
      [
        scaffoldScript,
        '--name=billing',
        '--title=计费中心',
        '--mode=remote',
        '--port=3005',
        `--root=${tmpRoot}`,
      ],
      { stdio: 'pipe' },
    );

    const appDir = path.join(tmpRoot, 'apps/billing');
    expect(fs.existsSync(path.join(appDir, 'rsbuild.config.ts'))).toBe(true);
    expect(fs.existsSync(path.join(appDir, 'src/module.ts'))).toBe(true);
    expect(fs.existsSync(path.join(appDir, 'src/bootstrap.tsx'))).toBe(true);
    expect(fs.existsSync(path.join(appDir, 'public/mockServiceWorker.js'))).toBe(true);

    const rsbuildCfg = fs.readFileSync(path.join(appDir, 'rsbuild.config.ts'), 'utf8');
    expect(rsbuildCfg).toContain("name: 'billing'");
    expect(rsbuildCfg).toContain('port: 3005');
    expect(rsbuildCfg).toContain('createEagleMfShared(false)');
  });
});
