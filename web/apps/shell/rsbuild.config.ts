import fs from 'node:fs';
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
      name: 'eagle_shell',
      // 入口 src/index.ts 已采用 async import('./bootstrap')，关闭 eager 以按共享包独立拆包并避免 4.9MB 首屏同步块
      shared: createEagleMfShared(false),
      dts: false,
    }),
    stripMockWorkerOnBuild(),
  ],
  source: {
    entry: {
      index: './src/index.ts',
    },
  },
  html: {
    template: './index.html',
  },
  dev: {
    // Playwright 多 worker 并行访问不同路由时关闭懒编译，杜绝 ChunkVersionError 并发抖动
    lazyCompilation: process.env.EAGLE_DISABLE_LAZY_COMPILE !== 'true',
  },
  server: {
    port: Number(process.env.PORT || 3000),
    proxy: createEagleGatewayProxy(),
  },
  output: {
    assetPrefix: '/',
    sourceMap: {
      js: process.env.EAGLE_GENERATE_SOURCEMAP === 'true' ? 'hidden-source-map' : false,
    },
  },
});
