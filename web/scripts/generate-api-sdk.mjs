#!/usr/bin/env node
/**
 * Eagle Cloud 离线优先 OpenAPI & 错误码契约生成器（P0/P1/P2 全闭环）
 *
 * 支持三种契约来源：
 *   1. 本地已提交快照（默认，CI 与 AI 编程离线零依赖）：
 *      pnpm gen:api
 *      pnpm gen:api --check
 *
 *   2. 从相邻后端仓同步离线契约快照（默认 ../eagle-cloud/docs/contracts/openapi）：
 *      pnpm gen:api --from-backend
 *      pnpm gen:api --from-backend=../eagle-cloud/docs/contracts/openapi
 *
 *   3. 从运行中的 eagle-gateway-service 实时拉取或比对：
 *      PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm gen:api --from-gateway
 *      PUBLIC_GATEWAY_URL=http://localhost:8080 pnpm gen:api --from-gateway --check
 *
 * 产物：
 *   - contracts/openapi/{auth,system}.openapi.json & error-codes.json
 *   - packages/api-sdk/src/generated/{auth,system}.d.ts
 *   - packages/api-sdk/src/generated/error-codes.ts
 *   - contracts/API_INDEX.md 与 contracts/domains/*.md（低 Token AI 契约导航索引）
 *   - 若存在 packages/contracts 目录，自动同步契约包产物
 */

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const contractsDir = path.join(rootDir, 'contracts');
const openapiDir = path.join(contractsDir, 'openapi');
const domainsDir = path.join(contractsDir, 'domains');
const sdkGeneratedDir = path.join(rootDir, 'packages/api-sdk/src/generated');
const contractsPkgDir = path.join(rootDir, 'packages/contracts');

const argv = process.argv.slice(2);
const checkOnly = argv.includes('--check');

function getFlagValue(prefix) {
  const exact = argv.find((arg) => arg === prefix);
  if (exact) return '';
  const matched = argv.find((arg) => arg.startsWith(`${prefix}=`));
  return matched ? matched.slice(prefix.length + 1) : undefined;
}

const fromBackendArg = getFlagValue('--from-backend');
const fromGatewayArg = getFlagValue('--from-gateway');
const gatewayUrl = (
  fromGatewayArg ||
  process.env.PUBLIC_GATEWAY_URL ||
  'http://localhost:8080'
).replace(/\/$/, '');

const OPENAPI_SERVICES = [
  { name: 'auth', file: 'auth.openapi.json', gatewayPrefix: '/auth' },
  { name: 'system', file: 'system.openapi.json', gatewayPrefix: '/system' },
];

const ERROR_CODES_FILE = 'error-codes.json';

/** Gateway 路由中直接透传给 auth-service（不加 /auth 前缀）的路径前缀 */
const AUTH_DIRECT_PREFIXES = ['/accounts', '/sms', '/oauth2', '/login', '/userinfo', '/connect'];

const TAG_SLUGS = {
  账号管理: 'accounts',
  短信服务: 'sms',
  短信验证码: 'sms',
  黑名单管理: 'blacklist',
  OAuth客户端管理: 'oauth-clients',
  OAuth2客户端管理: 'oauth-clients',
  'OAuth2 客户端管理': 'oauth-clients',
  微信网页登录: 'wechat-login',
  用户管理: 'users',
  角色管理: 'roles',
  文件管理: 'files',
  字典管理: 'dicts',
  系统日志: 'logs',
  日志管理: 'logs',
  登录日志: 'login-logs',
  审计日志: 'audit-logs',
  站内消息: 'messages',
  消息管理: 'messages',
  公告管理: 'announcements',
  '公告管理（后台）': 'announcements',
  用户公告: 'user-announcements',
  '公告（用户）': 'user-announcements',
  仪表盘: 'dashboard',
  系统监控: 'monitor',
  监控管理: 'monitor',
  租户管理: 'tenants',
  租户成员: 'tenant-members',
  租户成员管理: 'tenant-members',
  我的租户: 'my-tenants',
  租户邀请: 'tenant-invitations',
  'tenant-invitation-controller': 'tenant-invitations',
};

function slugifyTag(serviceName, tagName) {
  if (TAG_SLUGS[tagName]) {
    return `${serviceName}-${TAG_SLUGS[tagName]}`;
  }
  const ascii = tagName
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '');
  if (ascii) {
    return `${serviceName}-${ascii}`;
  }
  let hash = 0;
  for (const ch of tagName) {
    hash = (hash * 31 + ch.charCodeAt(0)) % 9973;
  }
  return `${serviceName}-tag-${hash}`;
}

function toGatewayPath(serviceName, rawPath) {
  if (serviceName === 'system') {
    return `/system${rawPath.startsWith('/') ? rawPath : `/${rawPath}`}`;
  }
  if (serviceName === 'auth') {
    const normalized = rawPath.startsWith('/') ? rawPath : `/${rawPath}`;
    if (AUTH_DIRECT_PREFIXES.some((p) => normalized === p || normalized.startsWith(`${p}/`))) {
      return normalized;
    }
    return `/auth${normalized}`;
  }
  return rawPath;
}

function summarizeSchema(schema) {
  if (!schema || typeof schema !== 'object') return 'void';
  if (typeof schema.$ref === 'string') {
    return schema.$ref.split('/').pop() ?? 'unknown';
  }
  if (Array.isArray(schema.anyOf)) {
    return schema.anyOf.map((item) => summarizeSchema(item)).join(' \\| ');
  }
  if (Array.isArray(schema.oneOf)) {
    return schema.oneOf.map((item) => summarizeSchema(item)).join(' \\| ');
  }
  const typeVal = Array.isArray(schema.type)
    ? schema.type.filter((t) => t !== 'null').join('\\|')
    : schema.type;
  if (typeVal === 'array') {
    return `${summarizeSchema(schema.items)}[]`;
  }
  if (typeVal === 'object' && schema.additionalProperties) {
    return `Record<string, ${summarizeSchema(schema.additionalProperties)}>`;
  }
  return typeVal || 'unknown';
}

function extractRequestSummary(op) {
  const content = op.requestBody?.content;
  if (!content || typeof content !== 'object') {
    const queryParams = (op.parameters ?? [])
      .filter((p) => p && p.in === 'query')
      .map((p) => p.name);
    if (queryParams.length > 0) {
      return `query(${queryParams.slice(0, 5).join(', ')}${queryParams.length > 5 ? ', ...' : ''})`;
    }
    return '—';
  }
  const mediaTypes = Object.keys(content);
  const preferred =
    content['application/json'] ??
    content['multipart/form-data'] ??
    (mediaTypes[0] ? content[mediaTypes[0]] : undefined);
  const schemaLabel = summarizeSchema(preferred?.schema);
  if (content['multipart/form-data'] && !content['application/json']) {
    return `multipart(${schemaLabel})`;
  }
  return schemaLabel;
}

function extractResponseSummary(op) {
  const responses = op.responses ?? {};
  const successStatuses = Object.keys(responses)
    .filter((code) => /^2\d\d$/.test(code))
    .sort();
  if (successStatuses.length === 0) return 'void';

  const parts = [];
  for (const status of successStatuses) {
    const resp = responses[status];
    if (status === '204') {
      parts.push('204 void');
      continue;
    }
    const content = resp?.content;
    if (!content || typeof content !== 'object') {
      parts.push(`${status} void`);
      continue;
    }
    const media =
      content['application/json'] ??
      content['*/*'] ??
      content['application/octet-stream'] ??
      Object.values(content)[0];
    const label = summarizeSchema(media?.schema);
    parts.push(successStatuses.length > 1 ? `${status} ${label}` : label);
  }
  return parts.join(' / ');
}

function formatAuth(op) {
  const auth = op['x-eagle-auth'];
  if (!auth || typeof auth !== 'object') return 'auth';
  if (auth.public) return 'public';
  const tags = [];
  if (auth.platformAdmin) tags.push('platformAdmin');
  if (Array.isArray(auth.roles) && auth.roles.length > 0) {
    tags.push(`role:${auth.roles.join(',')}`);
  }
  if (auth.selfAllowed) tags.push('self');
  return tags.length > 0 ? tags.join(' \\| ') : 'authenticated';
}

function formatFlags(op) {
  const flags = [];
  if (op['x-eagle-risk']) flags.push(`risk:${op['x-eagle-risk']}`);
  if (op['x-eagle-pagination']?.zeroBased) flags.push('paged(0-based)');
  if (op['x-eagle-idempotent']) {
    const hdr = op['x-eagle-idempotent'].header || 'Idempotency-Key';
    flags.push(`idempotent(${hdr})`);
  }
  if (op.deprecated) flags.push('deprecated');
  return flags.length > 0 ? flags.join(', ') : '—';
}

function formatErrors(op) {
  const errs = op['x-eagle-errors'];
  if (!Array.isArray(errs) || errs.length === 0) return '—';
  return errs.map((e) => `\`${e.name}(${e.code})\``).join(', ');
}

function generateErrorCodesTs(errorCatalog) {
  const codes = Array.isArray(errorCatalog?.codes) ? errorCatalog.codes : [];
  const nameCounts = new Map();
  for (const item of codes) {
    nameCounts.set(item.name, (nameCounts.get(item.name) ?? 0) + 1);
  }

  const constantLines = [];
  const metaLines = [];
  const usedConstKeys = new Set();

  for (const item of codes) {
    const domainPrefix = String(item.domain || 'common')
      .toUpperCase()
      .replace(/[^A-Z0-9]+/g, '_');
    let constKey =
      (nameCounts.get(item.name) ?? 0) > 1 ? `${domainPrefix}_${item.name}` : item.name;
    if (usedConstKeys.has(constKey)) {
      constKey = `${constKey}_${item.code}`;
    }
    usedConstKeys.add(constKey);

    constantLines.push(
      `  /** ${item.defaultMessage} (${item.messageKey}) */\n  ${constKey}: ${item.code},`,
    );
    metaLines.push(
      `  ${item.code}: {\n` +
        `    code: ${item.code},\n` +
        `    name: ${JSON.stringify(item.name)},\n` +
        `    domain: ${JSON.stringify(item.domain)},\n` +
        `    enumClass: ${JSON.stringify(item.enumClass)},\n` +
        `    messageKey: ${JSON.stringify(item.messageKey)},\n` +
        `    defaultMessage: ${JSON.stringify(item.defaultMessage)},\n` +
        '  },',
    );
  }

  return (
    '/**\n' +
    ' * 由 scripts/generate-api-sdk.mjs 基于后端 error-codes.json 自动生成，请勿手工编辑。\n' +
    ' * 同步命令：pnpm gen:api [--from-backend]\n' +
    ' */\n\n' +
    'export interface EagleErrorCodeMeta {\n' +
    '  readonly code: number;\n' +
    '  readonly name: string;\n' +
    '  readonly domain: string;\n' +
    '  readonly enumClass: string;\n' +
    '  readonly messageKey: string;\n' +
    '  readonly defaultMessage: string;\n' +
    '}\n\n' +
    'export const EAGLE_ERROR_CODE = {\n' +
    `${constantLines.join('\n')}\n` +
    '} as const;\n\n' +
    'export type EagleErrorCodeKey = keyof typeof EAGLE_ERROR_CODE;\n' +
    'export type EagleErrorCodeValue = (typeof EAGLE_ERROR_CODE)[EagleErrorCodeKey];\n\n' +
    'export const EAGLE_ERROR_BY_CODE: Readonly<Record<number, EagleErrorCodeMeta>> = {\n' +
    `${metaLines.join('\n')}\n` +
    '};\n\n' +
    'export function findEagleErrorMeta(code: number | undefined): EagleErrorCodeMeta | undefined {\n' +
    '  if (code === undefined) {\n' +
    '    return undefined;\n' +
    '  }\n' +
    '  return EAGLE_ERROR_BY_CODE[code];\n' +
    '}\n'
  );
}

function buildAiNavigationDocs(specs, errorCatalog) {
  const domainFiles = new Map();
  const indexRows = [];

  for (const { name: serviceName, spec } of specs) {
    const groups = new Map();
    const pathsObj = spec.paths ?? {};
    const sortedPaths = Object.keys(pathsObj).sort();

    for (const rawPath of sortedPaths) {
      const pathItem = pathsObj[rawPath] ?? {};
      const methods = ['get', 'post', 'put', 'patch', 'delete'].filter((m) => pathItem[m]);
      for (const method of methods) {
        const op = pathItem[method];
        const tag = Array.isArray(op.tags) && op.tags[0] ? op.tags[0] : 'default';
        if (!groups.has(tag)) {
          groups.set(tag, []);
        }
        groups.get(tag).push({
          method: method.toUpperCase(),
          rawPath,
          gatewayPath: toGatewayPath(serviceName, rawPath),
          op,
        });
      }
    }

    const sortedTags = [...groups.keys()].sort((a, b) => a.localeCompare(b, 'zh-CN'));
    for (const tag of sortedTags) {
      const ops = groups.get(tag);
      const slug = slugifyTag(serviceName, tag);
      const relDoc = `domains/${slug}.md`;
      const authSummary = [...new Set(ops.map((item) => formatAuth(item.op)))]
        .slice(0, 3)
        .join('; ');
      indexRows.push(
        `| \`${serviceName}\` | ${tag} | ${ops.length} | ${authSummary} | [${slug}.md](./${relDoc}) |`,
      );

      const opRows = ops.map(({ method, gatewayPath, op }) => {
        const opId = op.operationId ? `\`${op.operationId}\`` : '—';
        const summary = (op.summary || '—').replace(/\|/g, '\\|');
        return (
          `| ${opId} | \`${method} ${gatewayPath}\` | ${summary} | ` +
          `${formatAuth(op)} | ${formatFlags(op)} | ${extractRequestSummary(op)} → ${extractResponseSummary(op)} | ${formatErrors(op)} |`
        );
      });

      const docContent =
        `# ${serviceName.toUpperCase()} · ${tag}\n\n` +
        `> 自动生成自 \`contracts/openapi/${serviceName}.openapi.json\`，详细 TypeScript 类型见 ` +
        `\`packages/api-sdk/src/generated/${serviceName}.d.ts\`。\n\n` +
        '| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |\n' +
        '| --- | --- | --- | --- | --- | --- | --- |\n' +
        `${opRows.join('\n')}\n`;

      domainFiles.set(relDoc, docContent);
    }
  }

  const totalEndpoints = specs.reduce((acc, { spec }) => {
    return (
      acc +
      Object.values(spec.paths ?? {}).reduce((sum, item) => {
        return sum + ['get', 'post', 'put', 'patch', 'delete'].filter((m) => item?.[m]).length;
      }, 0)
    );
  }, 0);

  const errorCount = Array.isArray(errorCatalog?.codes) ? errorCatalog.codes.length : 0;

  const masterIndex =
    '# Eagle Cloud API 契约导航索引（AI 编程低 Token 入口）\n\n' +
    '> 由 `scripts/generate-api-sdk.mjs` 自动生成，请勿手工编辑。\n' +
    '> 同步命令：`pnpm gen:api`（本地快照）或 `pnpm gen:api --from-backend`（从相邻 `../eagle-cloud` 同步）。\n\n' +
    `- **契约覆盖**：${specs.length} 个服务域，共 **${totalEndpoints}** 个对外 REST 端点，**${errorCount}** 个结构化错误码。\n` +
    '- **推荐 AI 检索流程**：\n' +
    '  1. 先查下表定位业务域文档（`contracts/domains/<slug>.md`），获取精确路径、权限、分页、幂等与 Schema 名称；\n' +
    '  2. 需要字段级定义时，直接查看 `packages/api-sdk/src/generated/{auth,system}.d.ts` 中对应的 `components["schemas"][...]`；\n' +
    '  3. 错误码常量统一从 `@eagle/api-sdk` 引入 `EAGLE_ERROR_CODE` / `findEagleErrorMeta`，禁止硬编码魔法数字；\n' +
    '  4. 严禁手写后端 DTO `interface`；所有 API 封装应从 `generated/*.d.ts` 派生类型或通过 `systemContractClient` / `authContractClient` 调用。\n\n' +
    '## 业务域索引\n\n' +
    '| Service | Domain Tag | Endpoints | Auth Summary | Detail |\n' +
    '| --- | --- | ---: | --- | --- |\n' +
    `${indexRows.join('\n')}\n`;

  return { masterIndex, domainFiles };
}

function getOpenApiTsBin() {
  const localBin = path.join(
    rootDir,
    'node_modules/.bin',
    process.platform === 'win32' ? 'openapi-typescript.cmd' : 'openapi-typescript',
  );
  return fs.existsSync(localBin) ? localBin : 'openapi-typescript';
}

function runOpenApiTypescript(inputPathOrUrl, outFile) {
  const bin = getOpenApiTsBin();
  execFileSync(bin, [inputPathOrUrl, '-o', outFile], {
    stdio: 'pipe',
    cwd: rootDir,
  });
}

async function fetchGatewaySnapshot(service) {
  const url = `${gatewayUrl}/v3/api-docs/${service.name}`;
  const res = await fetch(url);
  if (!res.ok) {
    throw new Error(`HTTP ${res.status} when fetching ${url}`);
  }
  const text = await res.text();
  return `${JSON.stringify(JSON.parse(text), null, 2)}\n`;
}

function compareOrWrite(filePath, content, driftedFiles) {
  const rel = path.relative(rootDir, filePath);
  if (checkOnly) {
    const existing = fs.existsSync(filePath) ? fs.readFileSync(filePath, 'utf8') : '';
    if (existing !== content) {
      driftedFiles.push(rel);
    }
    return;
  }
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  fs.writeFileSync(filePath, content, 'utf8');
}

async function main() {
  const driftedFiles = [];
  fs.mkdirSync(openapiDir, { recursive: true });
  fs.mkdirSync(sdkGeneratedDir, { recursive: true });

  // 1. 如有外部来源，先拉取或拷贝契约 JSON
  if (fromBackendArg !== undefined) {
    const backendDir = path.resolve(
      rootDir,
      fromBackendArg || '../eagle-cloud/docs/contracts/openapi',
    );
    if (!fs.existsSync(backendDir)) {
      console.error(`❌ 未找到后端契约目录：${backendDir}`);
      console.error('   请先在后端仓库执行：./gradlew updateOpenApiContracts');
      process.exit(1);
    }
    for (const fileName of [...OPENAPI_SERVICES.map((s) => s.file), ERROR_CODES_FILE]) {
      const src = path.join(backendDir, fileName);
      if (!fs.existsSync(src)) {
        console.error(`❌ 后端契约目录缺少文件：${src}`);
        process.exit(1);
      }
      const raw = fs.readFileSync(src, 'utf8');
      compareOrWrite(path.join(openapiDir, fileName), raw, driftedFiles);
    }
    console.log(`📦 已从后端离线快照同步契约：${backendDir}`);
  } else if (fromGatewayArg !== undefined) {
    for (const service of OPENAPI_SERVICES) {
      try {
        const raw = await fetchGatewaySnapshot(service);
        compareOrWrite(path.join(openapiDir, service.file), raw, driftedFiles);
      } catch (err) {
        console.error(
          `❌ 从网关拉取 ${service.name} OpenAPI 失败（${gatewayUrl}）：${err instanceof Error ? err.message : String(err)}`,
        );
        process.exit(1);
      }
    }
    console.log(`🌐 已从运行中网关同步契约：${gatewayUrl}`);
  }

  // 2. 校验本地快照存在性并加载
  const loadedSpecs = [];
  for (const service of OPENAPI_SERVICES) {
    const snapshotPath = path.join(openapiDir, service.file);
    if (!fs.existsSync(snapshotPath)) {
      console.error(`❌ 缺少离线 OpenAPI 快照：${path.relative(rootDir, snapshotPath)}`);
      console.error('   请执行：pnpm gen:api --from-backend');
      process.exit(1);
    }
    const spec = JSON.parse(fs.readFileSync(snapshotPath, 'utf8'));
    loadedSpecs.push({ name: service.name, file: service.file, snapshotPath, spec });
  }

  const errorCodesPath = path.join(openapiDir, ERROR_CODES_FILE);
  const errorCatalog = fs.existsSync(errorCodesPath)
    ? JSON.parse(fs.readFileSync(errorCodesPath, 'utf8'))
    : { version: '1.0', codes: [] };

  // 3. 使用 openapi-typescript 生成强类型 .d.ts
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'eagle-openapi-gen-'));
  const generatedDtsContents = new Map();
  try {
    for (const { name, snapshotPath } of loadedSpecs) {
      const tmpOut = path.join(tmpDir, `${name}.d.ts`);
      runOpenApiTypescript(snapshotPath, tmpOut);
      const dtsContent = fs.readFileSync(tmpOut, 'utf8');
      generatedDtsContents.set(name, dtsContent);
      compareOrWrite(path.join(sdkGeneratedDir, `${name}.d.ts`), dtsContent, driftedFiles);
    }
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }

  // 4. 生成错误码 TypeScript 常量模块
  const errorCodesTs = generateErrorCodesTs(errorCatalog);
  compareOrWrite(path.join(sdkGeneratedDir, 'error-codes.ts'), errorCodesTs, driftedFiles);

  // 5. 生成低 Token AI 契约导航索引（contracts/API_INDEX.md 与 contracts/domains/*.md）
  const { masterIndex, domainFiles } = buildAiNavigationDocs(loadedSpecs, errorCatalog);
  compareOrWrite(path.join(contractsDir, 'API_INDEX.md'), masterIndex, driftedFiles);

  const expectedDomainRelPaths = new Set();
  for (const [relDoc, docContent] of domainFiles.entries()) {
    expectedDomainRelPaths.add(path.basename(relDoc));
    compareOrWrite(path.join(contractsDir, relDoc), docContent, driftedFiles);
  }

  // 清理已下线域的残留 markdown
  if (fs.existsSync(domainsDir)) {
    for (const entry of fs.readdirSync(domainsDir)) {
      if (entry.endsWith('.md') && !expectedDomainRelPaths.has(entry)) {
        const stalePath = path.join(domainsDir, entry);
        if (checkOnly) {
          driftedFiles.push(path.relative(rootDir, stalePath));
        } else {
          fs.rmSync(stalePath, { force: true });
        }
      }
    }
  }

  // 6. 若存在 @eagle/contracts 静态契约包，自动同步其发布源产物
  if (fs.existsSync(path.join(contractsPkgDir, 'package.json'))) {
    for (const { name, file, snapshotPath } of loadedSpecs) {
      compareOrWrite(
        path.join(contractsPkgDir, 'openapi', file),
        fs.readFileSync(snapshotPath, 'utf8'),
        driftedFiles,
      );
      compareOrWrite(
        path.join(contractsPkgDir, 'src/generated', `${name}.d.ts`),
        generatedDtsContents.get(name),
        driftedFiles,
      );
    }
    if (fs.existsSync(errorCodesPath)) {
      compareOrWrite(
        path.join(contractsPkgDir, 'openapi', ERROR_CODES_FILE),
        fs.readFileSync(errorCodesPath, 'utf8'),
        driftedFiles,
      );
    }
    compareOrWrite(
      path.join(contractsPkgDir, 'src/generated/error-codes.ts'),
      errorCodesTs,
      driftedFiles,
    );
    compareOrWrite(path.join(contractsPkgDir, 'API_INDEX.md'), masterIndex, driftedFiles);
  }

  if (checkOnly) {
    if (driftedFiles.length > 0) {
      console.error('❌ 检测到前端契约产物漂移，以下文件与 OpenAPI 快照不一致：');
      for (const rel of driftedFiles) {
        console.error(`   - ${rel}`);
      }
      console.error('请执行 `pnpm gen:api`（或 `pnpm gen:api --from-backend`）重新生成。');
      process.exit(1);
    }
    console.log('✅ OpenAPI 类型、错误码常量与 AI 契约索引校验一致，无漂移。');
    return;
  }

  console.log(
    `✅ 已生成 OpenAPI 类型（auth/system）、错误码常量（${errorCatalog.codes?.length ?? 0} 条）与 AI 契约索引（${domainFiles.size} 个域）。`,
  );
}

await main();
