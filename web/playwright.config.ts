import fs from 'node:fs';
import { defineConfig, devices } from '@playwright/test';

const live = process.env.EAGLE_LIVE_BACKEND === 'true';
const E2E_PORT = process.env.E2E_PORT || (live ? '3000' : '3100');
const BASE_URL = process.env.E2E_BASE_URL || `http://localhost:${E2E_PORT}`;

const hasSystemChrome =
  !process.env.CI &&
  (fs.existsSync('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome') ||
    fs.existsSync('/usr/bin/google-chrome'));

/**
 * Eagle Cloud Web 端到端冒烟与视觉回归测试配置（镜像后端 eagle-smoke-test）：
 * - 默认在独立端口 :3100 拉起 Dev Mock 基座，避免与本地日常开发的 :3000 端口冲突
 * - 本地若已安装 Chrome 则优先复用 `channel: 'chrome'`，免去大体积内核下载；CI 环境使用内置 Chromium
 * - 统一冻结动画与 1440x900 桌面视口，确保浅/深色视觉回归快照稳定可复现
 */
export default defineConfig({
  testDir: './e2e',
  snapshotPathTemplate: '{testDir}/__snapshots__/{platform}/{testFilePath}/{arg}{ext}',
  fullyParallel: true,
  workers: 2,
  timeout: 45_000,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 2 : 0,
  reporter: [['list'], ['html', { open: 'never' }]],
  expect: {
    toHaveScreenshot: {
      animations: 'disabled',
      maxDiffPixelRatio: 0.02,
    },
  },
  use: {
    baseURL: BASE_URL,
    viewport: { width: 1440, height: 900 },
    trace: 'on-first-retry',
  },
  projects: [
    {
      name: 'chromium',
      use: {
        ...devices['Desktop Chrome'],
        viewport: { width: 1440, height: 900 },
        ...(hasSystemChrome ? { channel: 'chrome' } : {}),
      },
    },
  ],
  webServer: process.env.E2E_BASE_URL
    ? undefined
    : {
        command: `PORT=${E2E_PORT} PUBLIC_ENABLE_MOCK=${!live} EAGLE_DISABLE_LAZY_COMPILE=true pnpm --filter @eagle/shell dev`,
        url: BASE_URL,
        reuseExistingServer: !live && !process.env.CI,
        timeout: 90_000,
      },
});
