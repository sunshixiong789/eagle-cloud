import { EagleThemeProvider } from '@eagle/ui';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { type RenderResult, render } from '@testing-library/react';
import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router';

export interface RenderWithProvidersOptions {
  initialEntries?: string[];
  queryClient?: QueryClient;
}

export function createTestQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        gcTime: 0,
      },
      mutations: {
        retry: false,
      },
    },
  });
}

/**
 * 业务页面切片标准测试渲染器：
 * 统一挂载 QueryClient（关闭重试）、MemoryRouter 与 EagleThemeProvider（AntD v6 + App Context）。
 */
export function renderWithProviders(
  ui: ReactElement,
  options: RenderWithProvidersOptions = {},
): RenderResult & { queryClient: QueryClient } {
  const queryClient = options.queryClient ?? createTestQueryClient();
  const initialEntries = options.initialEntries ?? ['/'];

  const result = render(
    <QueryClientProvider client={queryClient}>
      <EagleThemeProvider>
        <MemoryRouter initialEntries={initialEntries}>{ui}</MemoryRouter>
      </EagleThemeProvider>
    </QueryClientProvider>,
  );

  return {
    ...result,
    queryClient,
  };
}
