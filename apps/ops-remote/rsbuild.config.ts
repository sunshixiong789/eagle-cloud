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
      name: 'ops_remote',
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
    title: 'Eagle Ops Remote (Standalone Preview)',
  },
  server: {
    port: 3001,
    cors: true,
    proxy: createEagleGatewayProxy(),
  },
  output: {
    assetPrefix: 'auto',
    sourceMap: {
      js: process.env.EAGLE_GENERATE_SOURCEMAP === 'true' ? 'hidden-source-map' : false,
    },
  },
});
