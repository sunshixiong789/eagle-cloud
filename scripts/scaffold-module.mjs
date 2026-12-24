#!/usr/bin/env node
/**
 * Eagle Web 业务微模块一键脚手架生成器（镜像后端 `./gradlew scaffoldService`）
 *
 * 用法示例：
 *   1. 生成本地 Monorepo 业务模块（放入 modules/<name>，纯源码直装）：
 *      pnpm scaffold:module --name=order --title="订单中心"
 *
 *   2. 生成支持独立部署的 MF 2.0 远程微应用（放入 apps/<name>，物理隔离）：
 *      pnpm scaffold:module --name=billing --title="计费中心" --mode=remote --port=3002
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function parseArgs(argv) {
  const args = {};
  for (const item of argv) {
    if (!item.startsWith('--')) continue;
    const eqIndex = item.indexOf('=');
    if (eqIndex === -1) {
      args[item.slice(2)] = 'true';
    } else {
      args[item.slice(2, eqIndex)] = item.slice(eqIndex + 1);
    }
  }
  return args;
}

function toCamelCase(kebab) {
  return kebab.replace(/-([a-z])/g, (_, ch) => ch.toUpperCase());
}

function toPascalCase(kebab) {
  const camel = toCamelCase(kebab);
  return camel.charAt(0).toUpperCase() + camel.slice(1);
}

function toMfName(kebab) {
  return kebab.replace(/-/g, '_');
}

function writeFile(targetPath, content) {
  fs.mkdirSync(path.dirname(targetPath), { recursive: true });
  fs.writeFileSync(targetPath, content, 'utf8');
}

const args = parseArgs(process.argv.slice(2));
const outputRoot = args.root ? path.resolve(args.root) : rootDir;
const name = args.name?.trim();
const title = args.title?.trim() || name;
const mode = args.mode === 'remote' ? 'remote' : 'local';
const port = Number(args.port || 3002);

if (!name || !/^[a-z][a-z0-9-]*$/.test(name)) {
  console.error('错误：请提供合法的 kebab-case 模块名，例如：--name=order --title="订单中心"');
  process.exit(1);
}

const targetGroup = mode === 'remote' ? 'apps' : 'modules';
const moduleDir = path.join(outputRoot, targetGroup, name);
if (fs.existsSync(moduleDir)) {
  console.error(`错误：目录已存在 -> ${moduleDir}`);
  process.exit(1);
}

const camelName = toCamelCase(name);
const pascalName = toPascalCase(name);
const mfName = toMfName(name);
const pkgName = mode === 'remote' ? `@eagle/${name}` : `@eagle/module-${name}`;

const pkgJson =
  mode === 'remote'
    ? {
        name: pkgName,
        version: '0.1.0',
        private: true,
        type: 'module',
        exports: { '.': './src/module.ts' },
        scripts: {
          dev: 'rsbuild dev',
          build: 'rsbuild build',
          preview: 'rsbuild preview',
          typecheck: 'tsc --noEmit -p tsconfig.json',
        },
        dependencies: {
          '@ant-design/cssinjs': 'catalog:',
          '@ant-design/icons': 'catalog:',
          '@eagle/api-sdk': 'workspace:*',
          '@eagle/core': 'workspace:*',
          '@eagle/mocks': 'workspace:*',
          '@eagle/ui': 'workspace:*',
          '@tanstack/react-query': 'catalog:',
          antd: 'catalog:',
          react: 'catalog:',
          'react-dom': 'catalog:',
          'react-router': 'catalog:',
          zustand: 'catalog:',
        },
        devDependencies: {
          '@eagle/config': 'workspace:*',
          '@module-federation/rsbuild-plugin': 'catalog:',
          '@rsbuild/core': 'catalog:',
          '@rsbuild/plugin-react': 'catalog:',
          '@tailwindcss/postcss': 'catalog:',
          '@types/react': 'catalog:',
          '@types/react-dom': 'catalog:',
          tailwindcss: 'catalog:',
          typescript: 'catalog:',
        },
      }
    : {
        name: pkgName,
        version: '0.1.0',
        private: true,
        type: 'module',
        exports: { '.': './src/index.ts' },
        scripts: {
          typecheck: 'tsc --noEmit -p tsconfig.json',
        },
        dependencies: {
          '@eagle/api-sdk': 'workspace:*',
          '@eagle/core': 'workspace:*',
          '@eagle/ui': 'workspace:*',
        },
        peerDependencies: {
          '@ant-design/icons': '^6.0.0',
          '@tanstack/react-query': '^5.0.0',
          antd: '^6.0.0',
          react: '^19.0.0',
        },
        devDependencies: {
          '@ant-design/icons': 'catalog:',
          '@eagle/config': 'workspace:*',
          '@tanstack/react-query': 'catalog:',
          '@types/react': 'catalog:',
          antd: 'catalog:',
          react: 'catalog:',
          typescript: 'catalog:',
        },
      };

writeFile(path.join(moduleDir, 'package.json'), `${JSON.stringify(pkgJson, null, 2)}\n`);
writeFile(
  path.join(moduleDir, 'tsconfig.json'),
  `${JSON.stringify(
    {
      extends: '../../packages/config/tsconfig.react.json',
      include: mode === 'remote' ? ['src', 'rsbuild.config.ts'] : ['src'],
    },
    null,
    2,
  )}\n`,
);

writeFile(
  path.join(moduleDir, 'src/features/home', `${pascalName}HomePage.tsx`),
  `import { PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import {
  CopyableText,
  FilterBar,
  PageContainer,
  StatusBadge,
  useTableQueryState,
} from '@eagle/ui';
import { Button, Card, Input } from 'antd';
import { useState } from 'react';

const DEFAULT_FILTERS = { keyword: '' };

export function ${pascalName}HomePage() {
  const queryState = useTableQueryState({ defaultFilters: DEFAULT_FILTERS });
  const [keywordInput, setKeywordInput] = useState(queryState.filters.keyword ?? '');

  return (
    <PageContainer
      title="${title}"
      subtitle="遵循 DESIGN.md 标准骨架自动生成的 Feature-Sliced 业务页面"
      badge="${mode === 'remote' ? `MF 2.0 远程应用 ${mfName}` : `本地模块 ${pkgName}`}"
      extra={
        <Button type="primary" icon={<PlusOutlined />}>
          新建记录
        </Button>
      }
    >
      <FilterBar
        onSearch={() => queryState.setFilters({ keyword: keywordInput.trim() })}
        onReset={() => {
          setKeywordInput('');
          queryState.reset();
        }}
        hasActiveFilters={queryState.hasActiveFilters}
      >
        <Input
          allowClear
          placeholder="输入关键词检索"
          prefix={<SearchOutlined className="text-eagle-muted" />}
          value={keywordInput}
          onChange={(e) => setKeywordInput(e.target.value)}
          className="w-64"
        />
      </FilterBar>

      <Card
        title="模块接入指引"
        extra={<StatusBadge tone="success" label="已对齐 DESIGN.md" pulse />}
      >
        <div className="flex flex-col gap-2 text-sm text-eagle-muted">
          <div className="flex flex-wrap items-center gap-2">
            <span>业务垂直切片路径：</span>
            <CopyableText value="${targetGroup}/${name}/src/features/" />
          </div>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span>请组合 EagleTable (panel)、FormDrawer、QueryState 与 StatusBadge 搭建页面。</span>
            <Button size="small" icon={<ReloadOutlined />} onClick={() => queryState.reset()}>
              重置查询态
            </Button>
          </div>
        </div>
      </Card>
    </PageContainer>
  );
}
`,
);

const moduleExportCode = `import type { AppModule } from '@eagle/core';
import { ${pascalName}HomePage } from './features/home/${pascalName}HomePage';

export const ${camelName}Module: AppModule = {
  id: '${name}',
  name: '${title}',
  source: '${mode}',
  version: '0.1.0',
  locales: {
    'zh-CN': {
      '${name}.menu.home': '${title}',
    },
    'en-US': {
      '${name}.menu.home': '${pascalName}',
    },
  },
  menus: [
    {
      key: '${name}:home',
      label: '${name}.menu.home',
      path: '/${name}',
      icon: 'app',
      order: 60,
    },
  ],
  routes: [
    {
      path: '/${name}',
      title: '${name}.menu.home',
      element: ${pascalName}HomePage,
    },
  ],
};

export const appModule = ${camelName}Module;
export default ${camelName}Module;
`;

if (mode === 'remote') {
  writeFile(path.join(moduleDir, 'src/module.ts'), moduleExportCode);
  writeFile(
    path.join(moduleDir, 'src/env.d.ts'),
    `/// <reference types="@rsbuild/core/types" />

interface ImportMetaEnv {
  readonly PUBLIC_GATEWAY_URL?: string;
  readonly PUBLIC_ENABLE_MOCK?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv & {
    readonly DEV: boolean;
    readonly PROD: boolean;
    readonly MODE: string;
  };
}
`,
  );
  writeFile(
    path.join(moduleDir, 'postcss.config.mjs'),
    `export default {\n  plugins: {\n    '@tailwindcss/postcss': {},\n  },\n};\n`,
  );
  writeFile(
    path.join(moduleDir, 'rsbuild.config.ts'),
    `import fs from 'node:fs';
import path from 'node:path';
import { createEagleGatewayProxy, createEagleMfShared } from '@eagle/config/rsbuild-preset';
import { pluginModuleFederation } from '@module-federation/rsbuild-plugin';
import { defineConfig, type RsbuildPlugin } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';

function stripMockWorkerOnBuild(): RsbuildPlugin {
  return {
    name: 'eagle-strip-mock-worker-on-build',
    setup(api) {
      api.onAfterBuild(({ environments }) => {
        for (const env of Object.values(environments)) {
          fs.rmSync(path.join(env.distPath, 'mockServiceWorker.js'), { force: true });
        }
      });
    },
  };
}

export default defineConfig({
  plugins: [
    pluginReact(),
    pluginModuleFederation({
      name: '${mfName}',
      exposes: {
        './module': './src/module.ts',
      },
      shared: createEagleMfShared(false),
      dts: true,
    }),
    stripMockWorkerOnBuild(),
  ],
  source: {
    entry: {
      index: './src/index.ts',
    },
  },
  html: {
    title: '${title} (Standalone Preview)',
  },
  server: {
    port: ${port},
    cors: true,
    proxy: createEagleGatewayProxy(),
  },
  output: {
    assetPrefix: 'auto',
  },
});
`,
  );
  writeFile(
    path.join(moduleDir, 'src/bootstrap.tsx'),
    `import { useAuthStore } from '@eagle/core';
import { EagleThemeProvider } from '@eagle/ui';
import '@eagle/ui/styles/base.css';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { ${pascalName}HomePage } from './features/home/${pascalName}HomePage';

const queryClient = new QueryClient();

async function mountStandalonePreview(): Promise<void> {
  if (import.meta.env.DEV && (import.meta.env.PUBLIC_ENABLE_MOCK ?? 'true') === 'true') {
    useAuthStore.getState().loginAsDevMock('super_admin');
    const { startBrowserMockWorker } = await import('@eagle/mocks/browser');
    await startBrowserMockWorker();
  }

  const rootEl = document.getElementById('root');
  if (rootEl) {
    createRoot(rootEl).render(
      <StrictMode>
        <QueryClientProvider client={queryClient}>
          <EagleThemeProvider>
            <${pascalName}HomePage />
          </EagleThemeProvider>
        </QueryClientProvider>
      </StrictMode>,
    );
  }
}

void mountStandalonePreview();
`,
  );
  writeFile(path.join(moduleDir, 'src/index.ts'), `import('./bootstrap');\n`);
  const mswWorkerSrc = path.join(rootDir, 'apps/shell/public/mockServiceWorker.js');
  if (fs.existsSync(mswWorkerSrc)) {
    fs.mkdirSync(path.join(moduleDir, 'public'), { recursive: true });
    fs.copyFileSync(mswWorkerSrc, path.join(moduleDir, 'public/mockServiceWorker.js'));
  }
} else {
  writeFile(path.join(moduleDir, 'src/index.ts'), moduleExportCode);
}

console.log(
  `\n✅ 已生成 ${mode === 'remote' ? 'MF 2.0 远程微应用' : '本地业务微模块'}: ${targetGroup}/${name}`,
);
console.log('\n下一步接入基座 apps/shell：');
if (mode === 'local') {
  console.log(`  1. 在 apps/shell/package.json 添加 "${pkgName}": "workspace:*"`);
  console.log(`  2. 执行 pnpm install`);
  console.log(`  3. 在 apps/shell/src/modules/bootstrap-modules.ts 注册 ${camelName}Module\n`);
} else {
  console.log(`  1. 独立启动远程应用：pnpm --filter ${pkgName} dev (端口 :${port})`);
  console.log(
    `  2. 在运行期配置（env-config.js 或 bootstrap-modules.ts）中配置 remote：{ mfName: '${mfName}', entry: 'http://localhost:${port}/mf-manifest.json', displayName: '${title}' }\n`,
  );
}
