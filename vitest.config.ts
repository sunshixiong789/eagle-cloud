import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vitest/config';

const rootDir = path.dirname(fileURLToPath(import.meta.url));

export default defineConfig({
  resolve: {
    alias: {
      '@eagle/config/rsbuild-preset': path.resolve(
        rootDir,
        'packages/config/src/rsbuild-preset.ts',
      ),
      '@eagle/core/auth': path.resolve(rootDir, 'packages/core/src/auth/index.ts'),
      '@eagle/core/http': path.resolve(rootDir, 'packages/core/src/http/index.ts'),
      '@eagle/core/module': path.resolve(rootDir, 'packages/core/src/module/index.ts'),
      '@eagle/core/realtime': path.resolve(rootDir, 'packages/core/src/realtime/index.ts'),
      '@eagle/core/telemetry': path.resolve(rootDir, 'packages/core/src/telemetry/index.ts'),
      '@eagle/core': path.resolve(rootDir, 'packages/core/src/index.ts'),
      '@eagle/api-sdk': path.resolve(rootDir, 'packages/api-sdk/src/index.ts'),
      '@eagle/ui/chart': path.resolve(rootDir, 'packages/ui/src/chart.ts'),
      '@eagle/ui': path.resolve(rootDir, 'packages/ui/src/index.ts'),
      '@eagle/ai': path.resolve(rootDir, 'packages/ai/src/index.ts'),
      '@eagle/mocks/browser': path.resolve(rootDir, 'packages/mocks/src/browser.ts'),
      '@eagle/mocks/server': path.resolve(rootDir, 'packages/mocks/src/server.ts'),
      '@eagle/mocks/handlers': path.resolve(rootDir, 'packages/mocks/src/handlers.ts'),
      '@eagle/mocks': path.resolve(rootDir, 'packages/mocks/src/index.ts'),
    },
  },
  test: {
    environment: 'node',
    include: [
      'tests/**/*.test.ts',
      'packages/*/src/**/*.test.ts',
      'modules/*/src/**/*.test.ts',
      'apps/*/src/**/*.test.ts',
    ],
  },
});
