import { createEagleGatewayProxy, createEagleMfShared } from '@eagle/config/rsbuild-preset';
import { pluginModuleFederation } from '@module-federation/rsbuild-plugin';
import { defineConfig } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';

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
  },
});
