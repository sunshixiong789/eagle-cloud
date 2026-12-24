import { expect, type Page, test } from '@playwright/test';

async function loginAsMockAdmin(page: Page) {
  await page.goto('/login', { waitUntil: 'networkidle' });
  await page
    .getByRole('button', { name: /无需启动后端|平台超级管理员|超管|快速体验/i })
    .first()
    .click();
  await expect(page).toHaveURL(/\/system\/dashboard/);
}

async function applyThemeAndDensity(
  page: Page,
  scheme: 'light' | 'dark',
  density: 'comfortable' | 'compact' = 'comfortable',
) {
  await page.evaluate(
    ({ nextScheme, nextDensity }) => {
      localStorage.setItem('color-scheme', nextScheme);
      localStorage.setItem('eagle.density', nextDensity);
    },
    { nextScheme: scheme, nextDensity: density },
  );
  await page.reload({ waitUntil: 'networkidle' });
  await page.waitForTimeout(500);
}

test.describe('Visual Regression Baselines (Light / Dark / Compact / Narrow)', () => {
  test('login page light mode baseline', async ({ page }) => {
    await page.goto('/login');
    await applyThemeAndDensity(page, 'light', 'comfortable');
    await expect(page.getByText('Eagle Cloud 中台底座')).toBeVisible();
    await expect(page).toHaveScreenshot('login-light.png', { fullPage: true });
  });

  test('dashboard light and dark mode baselines', async ({ page }) => {
    await loginAsMockAdmin(page);
    await applyThemeAndDensity(page, 'light', 'comfortable');
    await expect(page.getByText('近 7 日登录活跃趋势')).toBeVisible();
    await expect(page).toHaveScreenshot('dashboard-light.png', { fullPage: true });

    await applyThemeAndDensity(page, 'dark', 'comfortable');
    await expect(page.getByText('近 7 日登录活跃趋势')).toBeVisible();
    await expect(page).toHaveScreenshot('dashboard-dark.png', { fullPage: true });
  });

  test('users management light & dark mode + roles compact density baselines', async ({ page }) => {
    await loginAsMockAdmin(page);
    await page.goto('/system/users');
    await applyThemeAndDensity(page, 'light', 'comfortable');
    await expect(page.getByText('super_admin', { exact: true })).toBeVisible();
    await expect(page).toHaveScreenshot('users-light.png', { fullPage: true });

    await applyThemeAndDensity(page, 'dark', 'comfortable');
    await expect(page.getByText('super_admin', { exact: true })).toBeVisible();
    await expect(page).toHaveScreenshot('users-dark.png', { fullPage: true });

    await page.goto('/system/roles');
    await applyThemeAndDensity(page, 'light', 'compact');
    await expect(page.getByText('平台超级管理员', { exact: true })).toBeVisible();
    await expect(page).toHaveScreenshot('roles-compact-light.png', { fullPage: true });
  });

  test('dev ui gallery light and dark mode baselines', async ({ page }) => {
    await loginAsMockAdmin(page);
    await page.goto('/__dev/ui-gallery');
    await applyThemeAndDensity(page, 'light', 'comfortable');
    await expect(page.getByText('1. 语义色彩 Token（DESIGN.md 单一真源）')).toBeVisible();
    await expect(page).toHaveScreenshot('ui-gallery-light.png');

    await applyThemeAndDensity(page, 'dark', 'compact');
    await expect(page.getByText('1. 语义色彩 Token（DESIGN.md 单一真源）')).toBeVisible();
    await expect(page).toHaveScreenshot('ui-gallery-dark-compact.png');
  });

  test('narrow viewport (880px) header stays single-line without clipping', async ({ page }) => {
    await page.setViewportSize({ width: 880, height: 800 });
    await loginAsMockAdmin(page);
    await applyThemeAndDensity(page, 'light', 'comfortable');

    const header = page.locator('header').first();
    const userBtn = page.getByTestId('header-user-trigger');
    const headerBox = await header.boundingBox();
    const userBox = await userBtn.boundingBox();

    expect(headerBox).not.toBeNull();
    expect(userBox).not.toBeNull();
    if (headerBox && userBox) {
      // 用户按钮必须完全落在顶栏内，且单行高度不超过 40px
      expect(userBox.x + userBox.width).toBeLessThanOrEqual(headerBox.x + headerBox.width + 1);
      expect(userBox.height).toBeLessThanOrEqual(40);
    }

    await expect(page).toHaveScreenshot('dashboard-narrow-880px.png');
  });
});
