import { fileApi } from '@eagle/api-sdk';
import { configureHttpClient, EagleApiError, z } from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { createZodFieldRules, createZodRule, formatApiError } from '@eagle/ui';
import { HttpResponse, http } from 'msw';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';

beforeAll(() => {
  configureHttpClient({ baseUrl: 'http://localhost:8080' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
});

afterAll(() => {
  mockServer.close();
});

describe('P1.3: File storage SDK (201/202 polling), Zod v4 form bridge, and error formatting', () => {
  it('uploads immediately on 201 and attaches Idempotency-Key', async () => {
    let seenKey: string | null = null;
    mockServer.use(
      http.post('*/system/api/files', ({ request }) => {
        seenKey = request.headers.get('Idempotency-Key');
        return HttpResponse.json(
          {
            id: 20001,
            originalName: 'demo.txt',
            size: 12,
            contentType: 'text/plain',
            uploadedBy: '10001',
            url: '/api/files/20001',
            uploadedAt: '2026-12-22T22:00:00',
          },
          { status: 201 },
        );
      }),
    );

    const file = new File(['hello world!'], 'demo.txt', { type: 'text/plain' });
    const res = await fileApi.uploadAndAwaitPublish(file);

    expect(seenKey).toBeTruthy();
    expect(res.status).toBe('published');
    expect(res.metadata.id).toBe(20001);
  });

  it('polls /api/files/{id}/info on 202 pending until published (200)', async () => {
    let pollCalls = 0;
    mockServer.use(
      http.post('*/system/api/files', () => {
        return HttpResponse.json(
          {
            id: 20002,
            originalName: 'staged.pdf',
            size: 2048,
            contentType: 'application/pdf',
            uploadedBy: '10001',
            url: '/api/files/20002',
            uploadedAt: '2026-12-22T22:00:00',
          },
          {
            status: 202,
            headers: { 'Retry-After': '1', Location: 'files/20002/info' },
          },
        );
      }),
      http.get('*/system/api/files/20002/info', () => {
        pollCalls += 1;
        if (pollCalls < 2) {
          return HttpResponse.json(
            {
              id: 20002,
              originalName: 'staged.pdf',
              size: 2048,
              contentType: 'application/pdf',
              uploadedBy: '10001',
              url: '/api/files/20002',
              uploadedAt: '2026-12-22T22:00:00',
            },
            { status: 202, headers: { 'Retry-After': '1' } },
          );
        }
        return HttpResponse.json({
          id: 20002,
          originalName: 'staged.pdf',
          size: 2048,
          contentType: 'application/pdf',
          uploadedBy: '10001',
          url: '/api/files/20002',
          uploadedAt: '2026-12-22T22:00:00',
        });
      }),
    );

    const statuses: string[] = [];
    const file = new File(['pdf-bytes'], 'staged.pdf', { type: 'application/pdf' });
    const outcome = await fileApi.uploadAndAwaitPublish(file, {
      pollIntervalMs: 5,
      onStatusChange: (o) => statuses.push(o.status),
    });

    expect(pollCalls).toBe(2);
    expect(outcome.status).toBe('published');
    expect(statuses).toEqual(['pending', 'pending', 'published']);
  });

  it('stops polling immediately when backend returns 409 (40010 recovery exhausted)', async () => {
    mockServer.use(
      http.post('*/system/api/files', () =>
        HttpResponse.json(
          {
            id: 20003,
            originalName: 'broken.pdf',
            size: 100,
            contentType: 'application/pdf',
            uploadedBy: '10001',
            url: '/api/files/20003',
            uploadedAt: '2026-12-22T22:00:00',
          },
          { status: 202, headers: { 'Retry-After': '1' } },
        ),
      ),
      http.get('*/system/api/files/20003/info', () =>
        HttpResponse.json(
          { status: 409, errorCode: 40010, message: 'Recovery exhausted' },
          { status: 409 },
        ),
      ),
    );

    const file = new File(['bad'], 'broken.pdf', { type: 'application/pdf' });
    await expect(fileApi.uploadAndAwaitPublish(file, { pollIntervalMs: 5 })).rejects.toMatchObject({
      status: 409,
      errorCode: 40010,
    });
  });

  it('validates AntD Form fields using Zod v4 schemas and formats backend error codes', async () => {
    const emailRule = createZodRule(z.email('邮箱格式不正确'));
    const validator = emailRule.validator;
    expect(validator).toBeDefined();
    await expect(validator?.({} as never, 'ok@eagle.io', () => {})).resolves.toBeUndefined();
    await expect(validator?.({} as never, 'not-an-email', () => {})).rejects.toThrow(
      '邮箱格式不正确',
    );

    const rules = createZodFieldRules({
      username: z.string().min(3, '至少 3 个字符'),
    });
    expect(rules.username).toHaveLength(1);

    const formatted = formatApiError(
      new EagleApiError('Quota exceeded', { status: 409, errorCode: 40011, traceId: 'abc123' }),
    );
    expect(formatted.description).toContain('配额不足');
    expect(formatted.traceId).toBe('abc123');
  });
});
