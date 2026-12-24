import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import zlib from 'node:zlib';
import { createEagleMfShared } from '@eagle/config/rsbuild-preset';
import { describe, expect, it } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

describe('Initial bundle split & lazy-loading budgets', () => {
  it('uses async MF shared negotiation (eager=false) on shell and excludes stateless @ant-design/icons from shared to allow tree-shaking', () => {
    const shellRsbuild = fs.readFileSync(
      path.join(rootDir, 'apps/shell/rsbuild.config.ts'),
      'utf8',
    );
    expect(shellRsbuild).toContain('createEagleMfShared(false)');
    expect(shellRsbuild).not.toContain('createEagleMfShared(true)');

    const shared = createEagleMfShared(false);
    expect(shared['@ant-design/icons']).toBeUndefined();
    expect(shared.react?.singleton).toBe(true);
    expect(shared.antd?.singleton).toBe(true);
  });

  it('isolates @antv/g2 behind @eagle/ui/chart subpath instead of @eagle/ui root barrel', () => {
    const uiBarrel = fs.readFileSync(path.join(rootDir, 'packages/ui/src/index.ts'), 'utf8');
    expect(uiBarrel).not.toContain('EagleChart');

    const chartEntry = fs.readFileSync(path.join(rootDir, 'packages/ui/src/chart.ts'), 'utf8');
    expect(chartEntry).toContain('EagleChart');

    const chartImpl = fs.readFileSync(
      path.join(rootDir, 'packages/ui/src/components/EagleChart.tsx'),
      'utf8',
    );
    expect(chartImpl).toContain("import('@antv/g2')");
    expect(chartImpl).not.toMatch(/^import\s+\{[^}]*\bChart\b[^}]*\}\s+from\s+'@antv\/g2'/m);
  });

  it('lazy-loads MainLayout, all system feature pages, and the heavy AI Copilot panel', () => {
    const shellBootstrap = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/bootstrap.tsx'),
      'utf8',
    );
    expect(shellBootstrap).not.toMatch(/^import\s+\{\s*MainLayout\s*\}\s+from\s+'/m);
    expect(shellBootstrap).toContain("import('./layout/MainLayout')");

    const systemIndex = fs.readFileSync(path.join(rootDir, 'modules/system/src/index.ts'), 'utf8');
    for (const page of ['DashboardPage', 'DictManagementPage', 'TenantOverviewPage']) {
      expect(systemIndex).not.toMatch(new RegExp(`^import\\s+\\{\\s*${page}\\s*\\}`, 'm'));
    }

    const copilotDrawer = fs.readFileSync(
      path.join(rootDir, 'packages/ai/src/components/EagleCopilotDrawer.tsx'),
      'utf8',
    );
    expect(copilotDrawer).not.toContain("from '@ai-sdk/react'");
    expect(copilotDrawer).toContain("import('./EagleCopilotPanel')");
  });

  it('keeps synchronous initial JS scripts referenced by apps/shell/dist/index.html within budget', () => {
    const distDir = path.join(rootDir, 'apps/shell/dist');
    const htmlPath = path.join(distDir, 'index.html');
    if (!fs.existsSync(htmlPath)) {
      return;
    }

    const html = fs.readFileSync(htmlPath, 'utf8');
    const scriptSrcs = [...html.matchAll(/<script[^>]+src="([^"]+)"/g)]
      .map((m) => m[1])
      .filter((src): src is string => typeof src === 'string' && src.startsWith('/static/js/'));

    expect(scriptSrcs.length).toBeGreaterThan(0);

    let totalRaw = 0;
    let totalGzip = 0;
    for (const src of scriptSrcs) {
      const filePath = path.join(distDir, src.replace(/^\//, ''));
      const buf = fs.readFileSync(filePath);
      totalRaw += buf.length;
      totalGzip += zlib.gzipSync(buf).length;
      // No single initial synchronous JS chunk should exceed 350 kB raw
      expect(buf.length).toBeLessThan(350 * 1024);
    }

    // Total initial sync JS < 400 kB raw and < 130 kB gzip (down from 5.13 MB raw / 1.42 MB gzip)
    expect(totalRaw).toBeLessThan(400 * 1024);
    expect(totalGzip).toBeLessThan(130 * 1024);
  });
});
