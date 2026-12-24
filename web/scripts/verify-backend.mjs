#!/usr/bin/env node
/**
 * Eagle Cloud 真实后端联调一键诊断脚本：
 * 检查后端网关健康状态、OAuth2 OIDC 元数据、OpenAPI 文档可达性以及当前前端 `.env` 配置。
 *
 * 用法：
 *   pnpm check:backend
 *   PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm check:backend
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function loadDotEnv(filePath) {
  if (!fs.existsSync(filePath)) return {};
  const result = {};
  for (const rawLine of fs.readFileSync(filePath, 'utf8').split('\n')) {
    const line = rawLine.trim();
    if (!line || line.startsWith('#')) continue;
    const eqIdx = line.indexOf('=');
    if (eqIdx === -1) continue;
    const key = line.slice(0, eqIdx).trim();
    const value = line
      .slice(eqIdx + 1)
      .trim()
      .replace(/^['"]|['"]$/g, '');
    result[key] = value;
  }
  return result;
}

const dotEnv = loadDotEnv(path.join(rootDir, '.env'));
const gatewayUrl = (
  process.env.PUBLIC_GATEWAY_URL ||
  dotEnv.PUBLIC_GATEWAY_URL ||
  'http://localhost:8080'
).replace(/\/$/, '');
const enableMock =
  (process.env.PUBLIC_ENABLE_MOCK ?? dotEnv.PUBLIC_ENABLE_MOCK ?? 'true') === 'true';

async function probeEndpoint(label, url, validate) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 8000);
  try {
    const res = await fetch(url, { signal: controller.signal });
    const text = await res.text();
    const detail = validate ? validate(res.status, text) : `HTTP ${res.status}`;
    return { ok: res.ok, label, url, status: res.status, detail };
  } catch (err) {
    const reason = err instanceof Error ? err.message : String(err);
    return { ok: false, label, url, status: 0, detail: reason };
  } finally {
    clearTimeout(timer);
  }
}

console.log(`\n🦅 Eagle Cloud 真实后端联调诊断\n`);
console.log(`  目标网关地址 : ${gatewayUrl}`);
console.log(
  `  当前 Mock 模式: ${enableMock ? '开启 (PUBLIC_ENABLE_MOCK=true)' : '关闭 (直连真实后端)'}`,
);
console.log('');

const checks = await Promise.all([
  probeEndpoint('网关健康检查', `${gatewayUrl}/actuator/health`, (status, body) => {
    try {
      const json = JSON.parse(body);
      return `HTTP ${status} (${json.status ?? 'ok'})`;
    } catch {
      return `HTTP ${status}`;
    }
  }),
  probeEndpoint(
    'OAuth2 OIDC 元数据',
    `${gatewayUrl}/.well-known/openid-configuration`,
    (status, body) => {
      try {
        const json = JSON.parse(body);
        return `HTTP ${status} (issuer: ${json.issuer ?? 'unknown'})`;
      } catch {
        return `HTTP ${status}`;
      }
    },
  ),
  probeEndpoint('OpenAPI · auth 域', `${gatewayUrl}/v3/api-docs/auth`),
  probeEndpoint('OpenAPI · system 域', `${gatewayUrl}/v3/api-docs/system`),
]);

let passedCount = 0;
for (const item of checks) {
  if (item.ok) passedCount += 1;
  console.log(`  ${item.ok ? '✅' : '❌'} ${item.label.padEnd(18)} ${item.detail}`);
  if (!item.ok) {
    console.log(`     └─ ${item.url}`);
  }
}

console.log('');

if (passedCount === checks.length) {
  console.log('🎉 后端网关、OAuth2 认证与 OpenAPI 均已就绪！建议下一步：');
  console.log('  1. 同步最新后端 TypeScript 契约：pnpm gen:api');
  if (enableMock) {
    console.log('  2. 在 .env 中设置 PUBLIC_ENABLE_MOCK=false 以关闭前端 MSW Mock');
  }
  console.log(
    '  3. 启动前端直连联调：pnpm dev（访问 http://localhost:3000/login 使用 PKCE / 短信登录）\n',
  );
} else {
  console.log('ℹ️  检测到部分后端端点暂未启动。如需联调真实后端，请按以下步骤操作：');
  const backendRoot = path.resolve(rootDir, '..');
  if (fs.existsSync(path.join(backendRoot, 'gradlew'))) {
    console.log(`  1. 在后端仓库启动单体或网关服务（已检测到本地目录：${backendRoot}）`);
  } else {
    console.log('  1. 启动 eagle-monolith-service 或 eagle-gateway-service（默认监听 :8080）');
  }
  console.log(
    '  2. 确认 eagle-auth-service 的 eagleWeb 客户端 redirect_uris 包含 http://localhost:3000/auth/callback，且 post_logout_redirect_uris 包含 http://localhost:3000/login',
  );
  console.log(
    '  3. 在 .env 中配置 PUBLIC_GATEWAY_URL=http://localhost:8080 与 PUBLIC_ENABLE_MOCK=false',
  );
  console.log('  4. 重新执行 pnpm check:backend && pnpm gen:api\n');
  if (process.argv.includes('--strict')) {
    process.exitCode = 1;
  }
}
