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
      'rsbuild-preset': './src/rsbuild-preset.ts',
    },
  },
  output: {
    target: 'node',
  },
});
