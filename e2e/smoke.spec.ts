import { expect, test } from '@playwright/test';

test.describe('Eagle Cloud Web Core Smoke Suite', () => {
  test('logs in via Dev Mock, navigates full system modules & UI gallery, and streams AI Copilot', async ({
    page,
  }) => {
    const consoleErrors: string[] = [];
    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        consoleErrors.push(msg.text());
      }
    });

    await page.goto('/login');

    // 1. 使用 Dev Mock 一键登录
    await page
      .getByRole('button', { name: /无需启动后端|平台超级管理员|超管|快速体验/i })
      .first()
      .click();
    await expect(page).toHaveURL(/\/system\/dashboard/);
    await expect(page.getByRole('heading', { name: '中台运行总览' })).toBeVisible();
    await expect(page.getByText('近 7 日登录活跃趋势')).toBeVisible();

    // 2. 用户管理：验证 FilterBar + URL 参数同步 + FormDrawer
    await page.getByRole('menuitem', { name: /用户管理|Users/i }).click();
    await expect(page).toHaveURL(/\/system\/users/);
    await expect(page.getByText('super_admin', { exact: true })).toBeVisible();

    await page.getByPlaceholder('按用户名或姓名检索').fill('super');
    await page.getByRole('button', { name: /查\s*询/ }).click();
    await expect(page).toHaveURL(/keyword=super/);
    await page.getByRole('button', { name: /重\s*置/ }).click();
    await expect(page).not.toHaveURL(/keyword=super/);

    await page.getByRole('button', { name: '新建账号' }).click();
    await expect(page.getByRole('button', { name: '确认创建' })).toBeVisible();
    await page.getByRole('button', { name: /取\s*消/ }).click();

    // 3. 其余核心系统管理域（角色、租户、字典、审计日志、文件、公告、个人中心）
    await page.getByRole('menuitem', { name: /角色权限|Roles/i }).click();
    await expect(page).toHaveURL(/\/system\/roles/);
    await expect(page.getByText('平台超级管理员', { exact: true })).toBeVisible();

    await page.getByRole('menuitem', { name: /多租户治理|Tenants/i }).click();
    await expect(page).toHaveURL(/\/system\/tenants/);
    await expect(page.getByRole('heading', { name: '多租户与成员治理' })).toBeVisible();

    await page.getByRole('menuitem', { name: /数据字典|Dicts/i }).click();
    await expect(page).toHaveURL(/\/system\/dicts/);
    await expect(page.getByRole('heading', { name: '数据字典管理' })).toBeVisible();

    await page.getByRole('menuitem', { name: /审计日志|Audit Logs/i }).click();
    await expect(page).toHaveURL(/\/system\/logs/);
    await expect(page.getByRole('heading', { name: '审计与登录日志中心' })).toBeVisible();

    await page.getByRole('menuitem', { name: /文件中心|File Storage/i }).click();
    await expect(page).toHaveURL(/\/system\/files/);
    await expect(page.getByText('eagle-cloud-architecture-v2.pdf')).toBeVisible();

    await page.getByRole('menuitem', { name: /公告管理|Announcements/i }).click();
    await expect(page).toHaveURL(/\/system\/announcements/);
    await expect(page.getByRole('heading', { name: '公告管理中心' })).toBeVisible();

    await page.getByRole('menuitem', { name: /个人中心|Profile/i }).click();
    await expect(page).toHaveURL(/\/system\/profile/);
    await expect(page.getByRole('heading', { name: '个人中心与安全设置' })).toBeVisible();

    // 4. 开发态 UI 组件画廊
    await page.getByRole('menuitem', { name: /UI 组件画廊|UI Gallery/i }).click();
    await expect(page).toHaveURL(/\/__dev\/ui-gallery/);
    await expect(page.getByText('1. 语义色彩 Token（DESIGN.md 单一真源）')).toBeVisible();

    // 5. 唤起全局 @eagle/ai Copilot 抽屉并验证流式对话响应
    await page.getByTestId('eagle-ai-trigger').click();
    await expect(page.getByText('Eagle AI Copilot')).toBeVisible();
    await page.getByTestId('eagle-ai-input').fill('分析当前租户活跃趋势');
    await page.getByTestId('eagle-ai-send').click();
    await expect(page.getByText(/近 7 日登录活跃呈稳步上升态势/)).toBeVisible({ timeout: 10_000 });

    expect(consoleErrors).toEqual([]);
  });
});
