import {
  hasAnyRole,
  isPlatformAdmin,
  type ModuleRouteConfig,
  moduleRegistry,
  useAuthStore,
} from '@eagle/core';
import { EagleThemeProvider, PageErrorBoundary, RemoteErrorBoundary } from '@eagle/ui';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Spin } from 'antd';
import { StrictMode, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { MainLayout } from './layout/MainLayout';
import { initializeShellRuntime } from './modules/bootstrap-modules';
import { AuthCallbackPage } from './pages/AuthCallbackPage';
import { ForbiddenPage, NotFoundPage } from './pages/ForbiddenPage';
import { LoginPage } from './pages/LoginPage';
import './styles/global.css';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

function ProtectedRoute({ route }: { route: ModuleRouteConfig }) {
  const user = useAuthStore((s) => s.user);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);
  const roles = user?.roles ?? [];

  if (route.platformAdminOnly && !isPlatformAdmin(roles, tenantEnabled)) {
    return <ForbiddenPage />;
  }
  if (!hasAnyRole(roles, route.roles)) {
    return <ForbiddenPage />;
  }

  const Component = route.element;
  return (
    <RemoteErrorBoundary moduleName={route.path}>
      <Suspense
        fallback={
          <div className="flex min-h-[40vh] items-center justify-center">
            <Spin />
          </div>
        }
      >
        <Component />
      </Suspense>
    </RemoteErrorBoundary>
  );
}

function RequireAuth() {
  const authenticated = useAuthStore((s) => s.authenticated);
  if (!authenticated) {
    return <Navigate to="/login" replace />;
  }
  return <MainLayout />;
}

function AppRouter() {
  const routes = moduleRegistry.getAllRoutes();

  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/auth/callback" element={<AuthCallbackPage />} />
        <Route element={<RequireAuth />}>
          <Route index element={<Navigate to="/system/dashboard" replace />} />
          {routes.map((route) => (
            <Route key={route.path} path={route.path} element={<ProtectedRoute route={route} />} />
          ))}
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Routes>
    </BrowserRouter>
  );
}

async function mount() {
  await initializeShellRuntime();
  const rootEl = document.getElementById('root');
  if (!rootEl) {
    return;
  }
  createRoot(rootEl).render(
    <StrictMode>
      <PageErrorBoundary level="app" scopeName="Eagle Shell">
        <QueryClientProvider client={queryClient}>
          <EagleThemeProvider>
            <AppRouter />
          </EagleThemeProvider>
        </QueryClientProvider>
      </PageErrorBoundary>
    </StrictMode>,
  );
}

void mount();
