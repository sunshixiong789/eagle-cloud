import { expect, test } from '@playwright/test';

const LIVE_ENABLED = process.env.EAGLE_LIVE_BACKEND === 'true';
const GATEWAY_URL = (process.env.PUBLIC_GATEWAY_URL || 'http://localhost:8080').replace(/\/$/, '');
const LIVE_USERNAME = process.env.EAGLE_LIVE_USERNAME || '';
const LIVE_PASSWORD = process.env.EAGLE_LIVE_PASSWORD || '';

/**
 * 真实后端全栈联调冒烟测试（镜像后端 eagle-smoke-test）：
 * - 默认跳过（不影响离线 CI）；当启动 eagle-monolith-service 或 eagle-gateway-service 后，
 *   通过 `E2E_BASE_URL=http://localhost:3000 EAGLE_LIVE_BACKEND=true pnpm test:e2e:live` 显式触发。
 * - 当同时提供 `EAGLE_LIVE_USERNAME` / `EAGLE_LIVE_PASSWORD` 时，会跑完完整真实全栈闭环：
 *   OAuth2 PKCE 授权跳转 → 真实后端登录 → /auth/callback 换票 → /system/* 真实业务页面与接口校验 →
 *   STOMP WebSocket 实时建连 → OIDC /connect/logout 彻底清理后端 SSO 会话并回跳 /login。
 */
test.describe('Live Backend Integration Smoke (eagle-cloud + eagle-cloud-web)', () => {
  test.skip(!LIVE_ENABLED, 'Set EAGLE_LIVE_BACKEND=true with running eagle-cloud backend to run.');

  test('verifies real gateway health, OIDC metadata, and OpenAPI docs', async ({ request }) => {
    const health = await request.get(`${GATEWAY_URL}/actuator/health`);
    expect(health.ok()).toBe(true);

    const oidc = await request.get(`${GATEWAY_URL}/.well-known/openid-configuration`);
    expect(oidc.ok()).toBe(true);
    const oidcJson = (await oidc.json()) as {
      authorization_endpoint?: string;
      token_endpoint?: string;
      end_session_endpoint?: string;
    };
    expect(oidcJson.authorization_endpoint).toContain('/oauth2/authorize');
    expect(oidcJson.token_endpoint).toContain('/oauth2/token');
    expect(oidcJson.end_session_endpoint).toContain('/connect/logout');

    const authDocs = await request.get(`${GATEWAY_URL}/v3/api-docs/auth`);
    expect(authDocs.ok()).toBe(true);

    const systemDocs = await request.get(`${GATEWAY_URL}/v3/api-docs/system`);
    expect(systemDocs.ok()).toBe(true);
  });

  test('completes full real PKCE login, system module queries, STOMP connect, and OIDC /connect/logout', async ({
    page,
  }) => {
    test.skip(
      !LIVE_USERNAME || !LIVE_PASSWORD,
      'Provide EAGLE_LIVE_USERNAME and EAGLE_LIVE_PASSWORD to run full PKCE + logout live journey.',
    );

    const consoleErrors: string[] = [];
    const failedApiCalls: string[] = [];

    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        consoleErrors.push(msg.text());
      }
    });
    page.on('response', (res) => {
      const url = res.url();
      if (
        (url.includes('/system/') || url.includes('/oauth2/') || url.includes('/accounts')) &&
        res.status() >= 400
      ) {
        failedApiCalls.push(`${res.status()} ${res.request().method()} ${url}`);
      }
    });

    // 1. 打开真实前端登录页（确认无 Dev Mock 快捷入口）
    await page.goto('/login');
    await expect(page.getByRole('button', { name: /前往 Eagle Auth 统一登录/ })).toBeVisible();
    await expect(page.getByText('无需启动后端')).toHaveCount(0);

    // 2. 触发标准 OAuth2 Authorization Code + S256 PKCE 跳转至后端认证中心
    await page.getByRole('button', { name: /前往 Eagle Auth 统一登录/ }).click();
    await page.waitForURL(
      (url) => url.origin === new URL(GATEWAY_URL).origin && url.pathname === '/login',
      {
        timeout: 15_000,
      },
    );

    // 3. 在真实 eagle-auth-service 登录页提交账号密码，完成 PKCE 回调与换票
    await page.locator('#username').fill(LIVE_USERNAME);
    await page.locator('#password').fill(LIVE_PASSWORD);
    await page.locator('#password-form button[type="submit"]').click();

    await page.waitForURL(/\/system\/dashboard/, { timeout: 20_000 });
    await expect(page.getByRole('heading', { name: '中台运行总览' })).toBeVisible();
    await expect(page.getByText('实时网关模式')).toBeVisible();

    // 4. 逐一巡检真实后端业务域页面（用户、角色、租户、字典、审计日志、文件、公告、个人中心）
    await page.getByRole('menuitem', { name: /用户管理|Users/i }).click();
    await expect(page).toHaveURL(/\/system\/users/);
    await expect(page.getByText(LIVE_USERNAME, { exact: true }).first()).toBeVisible({
      timeout: 10_000,
    });

    await page.getByRole('menuitem', { name: /角色权限|Roles/i }).click();
    await expect(page).toHaveURL(/\/system\/roles/);
    await expect(page.getByRole('heading', { name: /角色/ })).toBeVisible();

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
    await expect(page.getByRole('heading', { name: /文件/ })).toBeVisible();

    await page.getByRole('menuitem', { name: /公告管理|Announcements/i }).click();
    await expect(page).toHaveURL(/\/system\/announcements/);
    await expect(page.getByRole('heading', { name: '公告管理中心' })).toBeVisible();

    await page.getByRole('menuitem', { name: /个人中心|Profile/i }).click();
    await expect(page).toHaveURL(/\/system\/profile/);
    await expect(page.getByRole('heading', { name: '个人中心与安全设置' })).toBeVisible();

    // 5. 打开实时消息抽屉，验证真实 STOMP WebSocket 已使用 Bearer JWT 成功建连
    await page.getByRole('button', { name: /实时消息中心|Messages/i }).click();
    await expect(page.getByText('STOMP: connected')).toBeVisible({ timeout: 10_000 });
    await page.keyboard.press('Escape');

    // 6. 退出登录：验证 OIDC /connect/logout 彻底清理后端 SSO 会话并回跳 /login
    await page.getByTestId('header-user-trigger').click();
    await page.getByRole('menuitem', { name: /退出登录|Logout/i }).click();
    await page.waitForURL((url) => url.pathname === '/login', { timeout: 15_000 });
    await expect(page.getByRole('button', { name: /前往 Eagle Auth 统一登录/ })).toBeVisible();

    expect(failedApiCalls).toEqual([]);
    expect(consoleErrors).toEqual([]);
  });
});
