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
      '@eagle/contracts/error-codes': path.resolve(
        rootDir,
        'packages/contracts/src/generated/error-codes.ts',
      ),
      '@eagle/contracts': path.resolve(rootDir, 'packages/contracts/src/index.ts'),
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
    environmentOptions: {
      happyDOM: {
        url: 'http://localhost:3000',
      },
    },
    setupFiles: ['tests/setup/dom-setup.ts'],
    include: [
      'tests/**/*.test.{ts,tsx}',
      'packages/*/src/**/*.test.{ts,tsx}',
      'modules/*/src/**/*.test.{ts,tsx}',
      'apps/*/src/**/*.test.{ts,tsx}',
    ],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json-summary', 'lcov'],
      include: [
        'packages/core/src/**/*.{ts,tsx}',
        'packages/api-sdk/src/**/*.{ts,tsx}',
        'packages/ui/src/**/*.{ts,tsx}',
        'packages/ai/src/**/*.{ts,tsx}',
        'modules/*/src/**/*.{ts,tsx}',
      ],
      exclude: [
        '**/*.d.ts',
        '**/*.test.{ts,tsx}',
        '**/__tests__/**',
        '**/generated/**',
        '**/index.ts',
        '**/types.ts',
        '**/locales.ts',
      ],
      thresholds: {
        // 基座核心严格覆盖率门禁（对标后端 domain >= 60% 分支底线并持续棘轮上调）
        'packages/core/src/**/*.ts': {
          lines: 65,
          functions: 65,
          branches: 55,
        },
        'packages/api-sdk/src/**/*.ts': {
          lines: 65,
          functions: 60,
        },
      },
    },
  },
});
