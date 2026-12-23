import { expect, test } from '@playwright/test';

test.describe('Eagle Cloud Web Core Smoke Suite', () => {
  test('logs in via Dev Mock, navigates full system admin modules, and streams AI Copilot', async ({
    page,
  }) => {
    await page.goto('/login');

    // 1. 使用 Dev Mock 一键登录
    await page
      .getByRole('button', { name: /平台超级管理员|超管|快速体验/i })
      .first()
      .click();
    await expect(page).toHaveURL(/\/system\/dashboard/);
    await expect(page.getByText('中台运行总览')).toBeVisible();
    await expect(page.getByText('近 7 日登录活跃趋势')).toBeVisible();

    // 2. 遍历二期核心系统管理域（用户、角色、审计日志、文件、公告）
    await page.getByRole('menuitem', { name: /用户管理|Users/i }).click();
    await expect(page).toHaveURL(/\/system\/users/);
    await expect(page.getByText('super_admin')).toBeVisible();
    // 验证新建账号 FormDrawer 与 FilterBar
    await page.getByRole('button', { name: '新建账号' }).click();
    await expect(page.getByText('确认创建')).toBeVisible();
    await page.getByRole('button', { name: '取消' }).click();

    await page.getByRole('menuitem', { name: /角色权限|Roles/i }).click();
    await expect(page).toHaveURL(/\/system\/roles/);
    await expect(page.getByText('平台超级管理员')).toBeVisible();

    await page.getByRole('menuitem', { name: /审计日志|Audit Logs/i }).click();
    await expect(page).toHaveURL(/\/system\/logs/);
    await expect(page.getByText('审计与登录日志中心')).toBeVisible();

    await page.getByRole('menuitem', { name: /文件中心|File Storage/i }).click();
    await expect(page).toHaveURL(/\/system\/files/);
    await expect(page.getByText('eagle-cloud-architecture-v2.pdf')).toBeVisible();

    await page.getByRole('menuitem', { name: /公告管理|Announcements/i }).click();
    await expect(page).toHaveURL(/\/system\/announcements/);
    await expect(page.getByText('公告管理中心')).toBeVisible();

    // 3. 唤起全局 @eagle/ai Copilot 抽屉并验证流式对话响应
    await page.getByTestId('eagle-ai-trigger').click();
    await expect(page.getByText('Eagle AI Copilot')).toBeVisible();
    await page.getByTestId('eagle-ai-input').fill('分析当前租户活跃趋势');
    await page.getByTestId('eagle-ai-send').click();
    await expect(page.getByText(/近 7 日登录活跃呈稳步上升态势/)).toBeVisible({ timeout: 10_000 });
  });
});
