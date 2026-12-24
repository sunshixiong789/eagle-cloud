import { defineConfig } from '@rslib/core';

export default defineConfig({
  lib: [
    {
      format: 'esm',
      syntax: 'es2022',
      dts: true,
    },
  ],
  source: {
    entry: {
      index: './src/index.ts',
      auth: './src/auth/index.ts',
      http: './src/http/index.ts',
      module: './src/module/index.ts',
      realtime: './src/realtime/index.ts',
      telemetry: './src/telemetry/index.ts',
    },
  },
  output: {
    target: 'web',
  },
});
