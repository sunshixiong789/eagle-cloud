import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  EagleModuleRegistry,
  eagleTelemetry,
  isAllowedRemoteEntry,
  scrubTelemetryValue,
  scrubUrl,
  type TelemetryEvent,
} from '@eagle/core';
import { afterEach, describe, expect, it } from 'vitest';

import { workflowPath } from './workflow-path';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

const tempDirs: string[] = [];

afterEach(() => {
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop();
    if (dir && fs.existsSync(dir)) {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  }
});

describe('Phase 3: MF Remote Origin Allowlist, Telemetry PII Scrubbing & Release Governance', () => {
  it('enforces MF 2.0 remote entry origin allowlist and blocks untrusted or dangerous schemes', async () => {
    expect(isAllowedRemoteEntry('/remotes/ops/mf-manifest.json', [], 'https://app.eagle.io')).toBe(
      true,
    );
    expect(
      isAllowedRemoteEntry(
        'https://app.eagle.io/remotes/ops/mf-manifest.json',
        [],
        'https://app.eagle.io',
      ),
    ).toBe(true);
    expect(
      isAllowedRemoteEntry(
        'https://ops.eagle.io/mf-manifest.json',
        ['https://ops.eagle.io'],
        'https://app.eagle.io',
      ),
    ).toBe(true);

    // 未授权跨域与危险协议一律阻断
    expect(
      isAllowedRemoteEntry(
        'https://evil.example.com/mf-manifest.json',
        ['https://ops.eagle.io'],
        'https://app.eagle.io',
      ),
    ).toBe(false);
    expect(isAllowedRemoteEntry('javascript:alert(1)', [], 'https://app.eagle.io')).toBe(false);
    expect(isAllowedRemoteEntry('data:text/javascript,alert(1)', [], 'https://app.eagle.io')).toBe(
      false,
    );

    const registry = new EagleModuleRegistry();
    const loaded = await registry.registerRemote(
      {
        mfName: 'evil_remote',
        entry: 'https://evil.example.com/mf-manifest.json',
        displayName: 'Untrusted Remote',
      },
      undefined,
      {
        allowedOrigins: ['https://ops.eagle.io'],
        currentOrigin: 'https://app.eagle.io',
        enforceOriginPolicy: true,
      },
    );

    expect(loaded).toBeNull();
    expect(registry.getFailures()).toHaveLength(1);
    expect(registry.getFailures()[0]?.reason).toContain('Blocked untrusted remote entry');
  });

  it('scrubs sensitive tokens, query parameters, and phone numbers from telemetry events and attaches release context', () => {
    const fakeJwt = 'eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhZG1pbiJ9.signature123456';
    const scrubbedUrl = scrubUrl(
      `https://console.eagle.io/auth/callback?code=auth123&token=${fakeJwt}&page=2`,
    );
    expect(scrubbedUrl).toContain('code=%5BREDACTED%5D');
    expect(scrubbedUrl).toContain('token=%5BREDACTED%5D');
    expect(scrubbedUrl).toContain('page=2');
    expect(scrubbedUrl).not.toContain('auth123');
    expect(scrubbedUrl).not.toContain(fakeJwt);

    const scrubbedPayload = scrubTelemetryValue({
      message: `Auth failed with Bearer ${fakeJwt} for phone 13800138000`,
      password: 'plain-password',
      nested: { ok: true },
    }) as Record<string, unknown>;
    expect(scrubbedPayload.password).toBe('[REDACTED]');
    expect(String(scrubbedPayload.message)).toContain('[REDACTED_TOKEN]');
    expect(String(scrubbedPayload.message)).toContain('[REDACTED_PHONE]');
    expect(String(scrubbedPayload.message)).not.toContain('13800138000');

    const captured: TelemetryEvent[] = [];
    const remove = eagleTelemetry.addReporter({
      report: (evt) => captured.push(evt),
    });
    eagleTelemetry.configure({
      release: '1.2.3-test',
      getContext: () => ({ tenantId: 'eagle-hq', routePath: '/system/users' }),
    });

    eagleTelemetry.report({
      kind: 'custom',
      name: 'phase3.test',
      url: 'https://console.eagle.io/system/users?secret=xyz',
      payload: { phone: '13912345678', detail: 'ok' },
    });
    remove();

    const last = captured[captured.length - 1];
    expect(last?.release).toBe('1.2.3-test');
    expect(last?.tenantId).toBe('eagle-hq');
    expect(last?.routePath).toBe('/system/users');
    expect(last?.url).not.toContain('xyz');
    expect(last?.payload?.phone).toBe('[REDACTED]');
  });

  it('archives hidden SourceMaps with SHA-256 manifest and leaves zero .map files in public dist', () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-sourcemap-test-'));
    tempDirs.push(tmpRoot);
    const distDir = path.join(tmpRoot, 'dist');
    const outDir = path.join(tmpRoot, 'archive');
    fs.mkdirSync(path.join(distDir, 'static/js'), { recursive: true });
    fs.writeFileSync(path.join(distDir, 'static/js/app.js'), 'console.log("ok");\n', 'utf8');
    fs.writeFileSync(
      path.join(distDir, 'static/js/app.js.map'),
      '{"version":3,"sources":["app.ts"]}\n',
      'utf8',
    );

    execFileSync(
      'node',
      [
        path.join(rootDir, 'deploy/scripts/archive-sourcemaps.mjs'),
        `--dir=${distDir}`,
        `--out=${outDir}`,
        '--release=2.0.0',
      ],
      { stdio: 'pipe' },
    );

    // 公开目录 0 .map 残留，普通 JS 保留
    expect(fs.existsSync(path.join(distDir, 'static/js/app.js'))).toBe(true);
    expect(fs.existsSync(path.join(distDir, 'static/js/app.js.map'))).toBe(false);

    // 归档目录含 .map 与完整 SHA-256 manifest
    expect(fs.existsSync(path.join(outDir, 'static/js/app.js.map'))).toBe(true);
    const manifest = JSON.parse(fs.readFileSync(path.join(outDir, 'manifest.json'), 'utf8')) as {
      release: string;
      count: number;
      files: Array<{ path: string; sha256: string }>;
    };
    expect(manifest.release).toBe('2.0.0');
    expect(manifest.count).toBe(1);
    expect(manifest.files[0]?.path).toBe('static/js/app.js.map');
    expect(manifest.files[0]?.sha256).toMatch(/^[0-9a-f]{64}$/);
  });

  it('exports self-contained workflows without parent repository dependencies', () => {
    const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-web-export-'));
    tempDirs.push(tempDir);
    const output = path.join(tempDir, 'standalone');
    execFileSync(process.execPath, [
      path.join(rootDir, 'scripts/export-project-template.mjs'),
      '--name=sample-web',
      `--target=${output}`,
    ]);
    const ci = fs.readFileSync(path.join(output, '.github/workflows/ci.yml'), 'utf8');
    const release = fs.readFileSync(path.join(output, '.github/workflows/release.yml'), 'utf8');
    expect(ci).toContain('  pull_request:\n    branches: [main]\n');
    expect(ci).not.toContain('  workflow_call:');
    expect(ci).not.toContain('Validate fullstack Compose overlay');
    expect(release).toContain('"v*.*.*"');
    expect(release).toContain('GITHUB_REF_NAME#v');
    for (const workflow of [ci, release]) {
      expect(workflow).toContain('working-directory: .');
      expect(workflow).toContain('cache-dependency-path: pnpm-lock.yaml');
      expect(workflow).not.toContain('--from-backend');
      expect(workflow).not.toContain('web/');
    }
    expect(fs.existsSync(path.join(output, 'contracts/openapi/auth.openapi.json'))).toBe(true);
    expect(fs.existsSync(path.join(output, 'gradlew'))).toBe(false);

    // 导出后的独立前端仓文档与 AI 规范不得残留父仓库相对死链或全栈专属命令
    for (const relDoc of [
      'README.md',
      'AGENTS.md',
      '.agents/skills/eagle-web-module/SKILL.md',
      'docs/architecture/foundation-roadmap.md',
    ]) {
      const content = fs.readFileSync(path.join(output, relDoc), 'utf8');
      expect(content, relDoc).not.toContain('../README.md');
      expect(content, relDoc).not.toContain('../../../README.md');
      expect(content, relDoc).not.toContain('../.github/workflows/');
      expect(content, relDoc).not.toContain('pnpm --dir web');
      expect(content, relDoc).not.toContain('make api');
    }
  });

  it('stages @eagle/contracts publishable openapi snapshots and API_INDEX.md from web/contracts', () => {
    const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-contracts-stage-'));
    tempDirs.push(tempDir);
    execFileSync(process.execPath, [
      path.join(rootDir, 'packages/contracts/scripts/stage-assets.mjs'),
      `--out=${tempDir}`,
    ]);
    const pairs = [
      ['contracts/openapi/auth.openapi.json', 'openapi/auth.openapi.json'],
      ['contracts/openapi/system.openapi.json', 'openapi/system.openapi.json'],
      ['contracts/openapi/error-codes.json', 'openapi/error-codes.json'],
      ['contracts/API_INDEX.md', 'API_INDEX.md'],
    ] as const;
    for (const [srcRel, dstRel] of pairs) {
      expect(fs.readFileSync(path.join(tempDir, dstRel), 'utf8')).toBe(
        fs.readFileSync(path.join(rootDir, srcRel), 'utf8'),
      );
    }
  });

  it('defines release.yml with SemVer validation, SourceMap archival, Trivy scans, and rollback manifest', () => {
    const releaseYmlPath = workflowPath('release');
    expect(fs.existsSync(releaseYmlPath)).toBe(true);

    const releaseYml = fs.readFileSync(releaseYmlPath, 'utf8');
    expect(releaseYml).toContain('EAGLE_GENERATE_SOURCEMAP: "true"');
    expect(releaseYml).toContain('deploy/scripts/archive-sourcemaps.mjs');
    expect(releaseYml).toContain('aquasecurity/trivy-action');
    expect(releaseYml).toContain('production-release');
    expect(releaseYml).toContain('verified.json');

    const ciYml = fs.readFileSync(workflowPath('ci'), 'utf8');
    expect(ciYml).toContain('pnpm install --no-frozen-lockfile');
    expect(ciYml).toContain('pnpm test:coverage');
    if (path.basename(releaseYmlPath) === 'web-release.yml') {
      expect(releaseYml).toContain('"web-v*.*.*"');
      expect(releaseYml).toContain('GITHUB_REF_NAME#web-v');
      for (const workflow of [releaseYml, ciYml]) {
        expect(workflow).toContain('working-directory: web');
        expect(workflow).toContain('package_json_file: web/package.json');
        expect(workflow).toContain('cache-dependency-path: web/pnpm-lock.yaml');
        expect(workflow).toContain('pnpm gen:api --from-backend --check');
      }
    }
  });
});
