import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { smsApi } from '@eagle/api-sdk';
import { createEagleGatewayProxy } from '@eagle/config/rsbuild-preset';
import { configureHttpClient, tokenStorage } from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';

import { workflowPath } from './workflow-path';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

beforeAll(() => {
  configureHttpClient({ baseUrl: 'http://localhost:8080' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
  tokenStorage.clear();
});

afterAll(() => {
  mockServer.close();
});

describe('Phase 1: Production Discipline, Security Baselines & Quality Gates', () => {
  it('eliminates script-src unsafe-inline from CSP and externalizes theme init script', () => {
    const cspTpl = fs.readFileSync(
      path.join(rootDir, 'deploy/docker/security-headers.conf.template'),
      'utf8',
    );
    const scriptSrcMatch = cspTpl.match(/script-src\s+([^;]+);/);
    expect(scriptSrcMatch?.[1]).toBeDefined();
    expect(scriptSrcMatch?.[1]).not.toContain("'unsafe-inline'");

    const indexHtml = fs.readFileSync(path.join(rootDir, 'apps/shell/index.html'), 'utf8');
    expect(indexHtml).toContain('<script src="/theme-init.js"></script>');
    // 禁止在 index.html 中遗留无 src 的内联 <script> 块
    expect(indexHtml).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/i);
    expect(fs.existsSync(path.join(rootDir, 'apps/shell/public/theme-init.js'))).toBe(true);
  });

  it('proxies OIDC /connect in both dev proxy and Nginx while excluding /v3/api-docs from production Nginx', () => {
    const devProxy = createEagleGatewayProxy('http://localhost:8080');
    expect(devProxy['/connect']).toBeDefined();

    const nginxTpl = fs.readFileSync(
      path.join(rootDir, 'deploy/docker/nginx.conf.template'),
      'utf8',
    );
    const activeDirectives = nginxTpl
      .split('\n')
      .filter((line) => !line.trim().startsWith('#'))
      .join('\n');
    expect(activeDirectives).toContain('|connect|');
    expect(activeDirectives).not.toContain('v3/api-docs');
    expect(activeDirectives).toContain('alias /tmp/eagle-runtime/env-config.js;');
  });

  it('safely serializes env-config.js in entrypoint.sh against quote/newline injection and defaults AI off', () => {
    const entrypointPath = path.join(rootDir, 'deploy/docker/entrypoint.sh');
    const entrypoint = fs.readFileSync(entrypointPath, 'utf8');
    expect(entrypoint).toContain('EAGLE_ENABLE_AI:=false');

    // 提取 entrypoint.sh 中的序列化函数并在子 shell 中验证注入防御
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-entrypoint-test-'));
    try {
      const fnScript = entrypoint.slice(0, entrypoint.indexOf('# 2. 渲染 Nginx'));
      const renderBlock = entrypoint.slice(
        entrypoint.indexOf('mkdir -p '),
        entrypoint.indexOf('exec nginx'),
      );
      const testScript = `${fnScript}\n${renderBlock}\n`;

      execFileSync('sh', ['-c', testScript], {
        env: {
          ...process.env,
          EAGLE_RUNTIME_CONFIG_DIR: tmpDir,
          EAGLE_GATEWAY_URL: 'https://gw.example.com/"};alert(1);//',
          EAGLE_OAUTH_CLIENT_ID: 'eagleWeb',
          EAGLE_ENABLE_AI: 'invalid-js;alert(1)',
          EAGLE_REMOTES_JSON: 'not-an-array',
        },
        stdio: 'pipe',
      });

      const generated = fs.readFileSync(path.join(tmpDir, 'env-config.js'), 'utf8');
      const win: { __EAGLE_RUNTIME_CONFIG__?: Record<string, unknown> } = {};
      const evaluator = new Function('window', generated);
      evaluator(win);

      expect(win.__EAGLE_RUNTIME_CONFIG__).toMatchObject({
        gatewayUrl: 'https://gw.example.com/"};alert(1);//',
        oauthClientId: 'eagleWeb',
        tenantEnabled: true,
        enableMock: false,
        enableRemoteMf: false,
        enableAi: false,
        remotes: [],
      });
    } finally {
      fs.rmSync(tmpDir, { recursive: true, force: true });
    }
  });

  it('sends SMS verification code via public POST /sms/code without auth header', async () => {
    tokenStorage.set({
      accessToken: 'stale-token-should-not-be-sent',
      expiresAt: Date.now() + 60_000,
    });

    await expect(smsApi.sendCode('13800001234')).resolves.toBeUndefined();
    await expect(smsApi.sendCode('invalid-phone')).rejects.toMatchObject({
      name: 'EagleApiError',
      status: 400,
    });
  });

  it('enforces strict Biome error rules, full pnpm check gate, and CI security scanning', () => {
    const biome = JSON.parse(fs.readFileSync(path.join(rootDir, 'biome.json'), 'utf8')) as {
      linter?: {
        rules?: {
          style?: { noNonNullAssertion?: string };
          suspicious?: { noExplicitAny?: string };
          correctness?: { useExhaustiveDependencies?: string };
        };
      };
    };
    expect(biome.linter?.rules?.style?.noNonNullAssertion).toBe('error');
    expect(biome.linter?.rules?.suspicious?.noExplicitAny).toBe('error');
    expect(biome.linter?.rules?.correctness?.useExhaustiveDependencies).toBe('error');

    const pkg = JSON.parse(fs.readFileSync(path.join(rootDir, 'package.json'), 'utf8')) as {
      scripts?: Record<string, string>;
    };
    expect(pkg.scripts?.lint).toContain('--error-on-warnings');
    expect(pkg.scripts?.check).toContain('pnpm gen:api --check');
    expect(pkg.scripts?.check).toContain('pnpm run lint:antd');

    const ci = fs.readFileSync(workflowPath('ci'), 'utf8');
    expect(ci).toContain('permissions:\n  contents: read');
    expect(ci).toContain('persist-credentials: false');
    expect(ci).toContain('aquasecurity/trivy-action');
    expect(ci).toContain('pnpm audit --registry=https://registry.npmjs.org --audit-level=high');
  });
});
