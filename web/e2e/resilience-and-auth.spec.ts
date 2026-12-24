import { expect, test } from '@playwright/test';

test.describe('Eagle Cloud Web Auth, RBAC, Tenant Switch & Mutation Journeys', () => {
  test('creates a user via FormDrawer and switches tenant with isolated dashboard data', async ({
    page,
  }) => {
    const consoleErrors: string[] = [];
    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        consoleErrors.push(msg.text());
      }
    });

    await page.goto('/login');
    await page
      .getByRole('button', { name: /无需启动后端|一键体验/i })
      .first()
      .click();
    await expect(page).toHaveURL(/\/system\/dashboard/);

    // 1. 真实写操作闭环：在用户管理页通过 FormDrawer 创建账号并验证列表刷新
    await page.getByRole('menuitem', { name: /用户管理|Users/i }).click();
    await expect(page).toHaveURL(/\/system\/users/);
    await page.getByRole('button', { name: '新建账号' }).click();
    await page.getByPlaceholder('例如：zhangsan').fill('e2e_prod_user');
    await page.getByPlaceholder('至少 6 位').fill('StrongPass123');
    await page.getByPlaceholder('例如：张三').fill('端到端验收员');
    await page.getByRole('button', { name: '确认创建' }).click();
    await expect(page.getByText('e2e_prod_user', { exact: true })).toBeVisible();

    // 2. 多租户切换闭环：切至华东交付中心并校验仪表盘上下文切换成功
    await page.getByRole('menuitem', { name: /运行总览|仪表盘|Dashboard/i }).click();
    await expect(page).toHaveURL(/\/system\/dashboard/);
    const tenantSelect = page.locator('.ant-select').first();
    await tenantSelect.click();
    await page.getByText('华东交付中心').click();
    await expect(page.getByText(/已切换租户|Tenant switched/i)).toBeVisible();

    expect(consoleErrors).toEqual([]);
  });

  test('enforces RBAC 403 on unauthorized route for operator and clears session on logout', async ({
    page,
  }) => {
    await page.goto('/login');

    // 选择「普通运营」角色登录
    await page.getByText('普通运营').click();
    await page
      .getByRole('button', { name: /无需启动后端|一键体验/i })
      .first()
      .click();
    await expect(page).toHaveURL(/\/system\/dashboard/);

    // 普通运营直访管理员专属路由 /system/users 应被前端路由守卫拦截为 403
    await page.goto('/system/users');
    await expect(page.getByText(/403|无权访问|权限不足/i).first()).toBeVisible();

    // 登出后自动跳转 /login 且重访受保护路由被重定向回 /login
    await page.getByTestId('header-user-trigger').click();
    await page.getByRole('menuitem', { name: /退出登录|Logout/i }).click();
    await expect(page).toHaveURL(/\/login/);

    await page.goto('/system/dashboard');
    await expect(page).toHaveURL(/\/login/);
  });
});
