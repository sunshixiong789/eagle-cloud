import { useAuthStore } from '@eagle/core';
import { EagleThemeProvider } from '@eagle/ui';
import '@eagle/ui/styles/base.css';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Tabs } from 'antd';
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { OnlineUsersPage } from './pages/OnlineUsersPage';
import { ServiceMonitorPage } from './pages/ServiceMonitorPage';

const queryClient = new QueryClient();

async function mountStandalonePreview(): Promise<void> {
  if (import.meta.env.DEV && (import.meta.env.PUBLIC_ENABLE_MOCK ?? 'true') === 'true') {
    useAuthStore.getState().loginAsDevMock('super_admin');
    const { startBrowserMockWorker } = await import('@eagle/mocks/browser');
    await startBrowserMockWorker();
  }

  const rootEl = document.getElementById('root');
  if (rootEl) {
    createRoot(rootEl).render(
      <StrictMode>
        <QueryClientProvider client={queryClient}>
          <EagleThemeProvider>
            <div className="min-h-screen p-4">
              <Tabs
                defaultActiveKey="services"
                items={[
                  { key: 'services', label: '微服务健康监控', children: <ServiceMonitorPage /> },
                  { key: 'online', label: '在线会话管理', children: <OnlineUsersPage /> },
                ]}
              />
            </div>
          </EagleThemeProvider>
        </QueryClientProvider>
      </StrictMode>,
    );
  }
}

void mountStandalonePreview();
