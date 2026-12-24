import type {
  DashboardStatsResponse,
  DictItemResponse,
  DictResponse,
  LoginTrendResponse,
  LogSummaryResponse,
  OnlineUserListResponse,
  ServiceStatusResponse,
  UserMessageResponse,
} from '@eagle/api-sdk';
import type { SpringPage, TenantOption } from '@eagle/core';
import { HttpResponse, http } from 'msw';
import {
  buildMockSpringPage,
  initialMockMessages,
  initialMockOnlineUsers,
  mockDashboardStatsByTenant,
  mockDictItemsMap,
  mockDictList,
  mockLoginTrends,
  mockLogSummaries,
  mockServices,
  mockTenantsList,
} from './data';
import { resetSystemMockState, systemDomainMockHandlers } from './system-handlers';

let messagesState = [...initialMockMessages];
let onlineUsersState: OnlineUserListResponse = {
  ...initialMockOnlineUsers,
  users: [...initialMockOnlineUsers.users],
};

function extractTenantFromAuthHeader(request: Request): string {
  const auth = request.headers.get('Authorization') ?? '';
  const match = auth.match(/Bearer\s+mock\.[^.]+\.([^\s]+)/);
  return match?.[1] ?? 'eagle-hq';
}

export function resetMockHandlersState(): void {
  messagesState = [...initialMockMessages];
  onlineUsersState = {
    ...initialMockOnlineUsers,
    users: [...initialMockOnlineUsers.users],
  };
  resetSystemMockState();
}

/**
 * 统一 MSW 网络层拦截处理器（Dev 演示态、Vitest 与 Playwright 共用一套真实 HTTP 契约）
 */
export const eagleMockHandlers = [
  http.get('*/system/dashboard/stats', ({ request }) => {
    const tid = extractTenantFromAuthHeader(request);
    return HttpResponse.json<DashboardStatsResponse>(
      mockDashboardStatsByTenant[tid] ?? mockDashboardStatsByTenant['eagle-hq'],
    );
  }),

  http.get('*/system/dashboard/login-trend', ({ request }) => {
    const url = new URL(request.url);
    const days = Number(url.searchParams.get('days') ?? 7);
    return HttpResponse.json<LoginTrendResponse[]>(mockLoginTrends.slice(-days));
  }),

  http.get('*/system/dashboard/log-summary', () => {
    return HttpResponse.json<LogSummaryResponse[]>(mockLogSummaries);
  }),

  http.get('*/system/dicts', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    return HttpResponse.json<SpringPage<DictResponse>>(
      buildMockSpringPage(mockDictList, page, size),
    );
  }),

  http.get('*/system/dicts/:dictId/items', ({ params }) => {
    const dictId = Number(params.dictId);
    return HttpResponse.json<DictItemResponse[]>(mockDictItemsMap[dictId] ?? []);
  }),

  http.get('*/system/messages', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 20);
    return HttpResponse.json<SpringPage<UserMessageResponse>>(
      buildMockSpringPage(messagesState, page, size),
    );
  }),

  http.get('*/system/messages/unread-count', () => {
    return HttpResponse.json({ count: messagesState.filter((m) => !m.isRead).length });
  }),

  http.patch('*/system/messages/:id/read', ({ params }) => {
    const id = Number(params.id);
    messagesState = messagesState.map((m) => (m.id === id ? { ...m, isRead: true } : m));
    return new HttpResponse(null, { status: 204 });
  }),

  http.patch('*/system/messages/read-all', () => {
    let updated = 0;
    messagesState = messagesState.map((m) => {
      if (!m.isRead) {
        updated += 1;
        return { ...m, isRead: true };
      }
      return m;
    });
    return HttpResponse.json({ updated });
  }),

  http.get('*/system/monitor/services', () => {
    return HttpResponse.json<ServiceStatusResponse[]>(mockServices);
  }),

  http.get('*/system/monitor/online-users', () => {
    return HttpResponse.json<OnlineUserListResponse>(onlineUsersState);
  }),

  http.delete('*/system/monitor/online-users/:tokenId', ({ params }) => {
    const tokenId = decodeURIComponent(String(params.tokenId));
    const nextUsers = onlineUsersState.users.filter((u) => u.tokenId !== tokenId);
    onlineUsersState = { totalCount: nextUsers.length, users: nextUsers };
    return new HttpResponse(null, { status: 204 });
  }),

  http.get('*/system/api/tenants/mine', ({ request }) => {
    const currentTenant = extractTenantFromAuthHeader(request);
    return HttpResponse.json<TenantOption[]>(
      mockTenantsList.map((t) => ({ ...t, current: t.tenantId === currentTenant })),
    );
  }),

  http.post('*/sms/code', ({ request }) => {
    const url = new URL(request.url);
    const phone = url.searchParams.get('phone') ?? '';
    if (!/^1\d{10}$/.test(phone)) {
      return HttpResponse.json(
        { status: 400, errorCode: 10002, message: '请输入有效的 11 位手机号' },
        { status: 400 },
      );
    }
    return new HttpResponse(null, { status: 200 });
  }),

  http.post('*/sms/code/reset', ({ request }) => {
    const url = new URL(request.url);
    const phone = url.searchParams.get('phone') ?? '';
    if (!/^1\d{10}$/.test(phone)) {
      return HttpResponse.json(
        { status: 400, errorCode: 10002, message: '请输入有效的 11 位手机号' },
        { status: 400 },
      );
    }
    return new HttpResponse(null, { status: 200 });
  }),

  // 系统管理二期领域处理器（用户、角色、租户与成员、审计日志、文件存储、公告、认证账号）
  ...systemDomainMockHandlers,

  // AI 原生底座流式对话 Mock（严格遵循 Vercel AI SDK v7 UI Message Stream SSE 协议，含 @antv/gpt-vis 图表块）
  http.post('*/system/api/ai/chat', async ({ request }) => {
    const body = (await request.json().catch(() => ({}))) as {
      tenantId?: string;
      pageContexts?: Array<{ title?: string; routePath?: string }>;
      availableTools?: Array<{ name: string; title: string; riskLevel: string }>;
    };
    const tid = body.tenantId || extractTenantFromAuthHeader(request);
    const ctxSummary =
      body.pageContexts?.map((c) => c.title || c.routePath).join('、') || '通用中台上下文';
    const toolsCount = body.availableTools?.length ?? 0;

    const reasoningText = `已识别当前租户上下文「${tid}」，活跃页面上下文：${ctxSummary}，当前角色可用受控工具 ${toolsCount} 个。正在结合近 7 日活跃指标生成分析结论与可视化图表...`;
    const replyMarkdown = [
      `当前租户 **${tid}** 近 7 日登录活跃呈稳步上升态势（最新单日 **412** 次，环比 **+14.6%**）。`,
      '',
      '```vis',
      'vis line',
      'data',
      '  - time 12-16',
      '    value 318',
      '  - time 12-17',
      '    value 342',
      '  - time 12-18',
      '    value 365',
      '  - time 12-19',
      '    value 290',
      '  - time 12-20',
      '    value 245',
      '  - time 12-21',
      '    value 359',
      '  - time 12-22',
      '    value 412',
      'axisXTitle 日期',
      'axisYTitle 登录次数',
      '```',
      '',
      `> 当前页面上下文：**${ctxSummary}** · 已授权受控动作：**${toolsCount}** 项（写操作默认经人工确认卡保护）。`,
    ].join('\n');

    const encoder = new TextEncoder();
    const chunks = [
      { type: 'start', messageId: `msg-${Date.now()}` },
      { type: 'start-step' },
      { type: 'reasoning-start', id: 'r-1' },
      { type: 'reasoning-delta', id: 'r-1', delta: reasoningText },
      { type: 'reasoning-end', id: 'r-1' },
      { type: 'text-start', id: 't-1' },
      { type: 'text-delta', id: 't-1', delta: replyMarkdown },
      { type: 'text-end', id: 't-1' },
      { type: 'finish-step' },
      { type: 'finish', finishReason: 'stop' },
    ];

    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        for (const chunk of chunks) {
          controller.enqueue(encoder.encode(`data: ${JSON.stringify(chunk)}\n\n`));
        }
        controller.enqueue(encoder.encode('data: [DONE]\n\n'));
        controller.close();
      },
    });

    return new HttpResponse(stream, {
      status: 200,
      headers: {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache',
        'x-vercel-ai-ui-message-stream': 'v1',
      },
    });
  }),
];
