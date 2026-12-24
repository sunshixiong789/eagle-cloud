import {
  LoginOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  TeamOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import { dashboardApi } from '@eagle/api-sdk';
import { useAuthStore } from '@eagle/core';
import { PageContainer, QueryState, StatCard, StatusBadge } from '@eagle/ui';
import { EagleChart } from '@eagle/ui/chart';
import { useQuery } from '@tanstack/react-query';
import { Button, Card } from 'antd';
import { useMemo } from 'react';

export function DashboardPage() {
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');
  const mockMode = useAuthStore((s) => s.mockMode);

  const statsQuery = useQuery({
    queryKey: ['system', 'dashboard', 'stats', tenantId, mockMode],
    queryFn: ({ signal }) => dashboardApi.getStats(signal),
  });

  const trendQuery = useQuery({
    queryKey: ['system', 'dashboard', 'trend', tenantId, mockMode],
    queryFn: ({ signal }) => dashboardApi.getLoginTrend(7, signal),
  });

  const logSummaryQuery = useQuery({
    queryKey: ['system', 'dashboard', 'log-summary', tenantId, mockMode],
    queryFn: ({ signal }) => dashboardApi.getLogSummary(signal),
  });

  const stats = statsQuery.data;
  const loginDelta = stats?.todayLoginVsYesterday ?? 0;
  const exceptionCount = stats?.todayExceptionCount ?? 0;

  const loginTrendSpec = useMemo(
    () => ({
      type: 'view' as const,
      data: trendQuery.data ?? [],
      encode: { x: 'date', y: 'count' },
      axis: {
        x: { title: false },
        y: { title: '登录次数' },
      },
      children: [
        {
          type: 'area' as const,
          style: { fillOpacity: 0.16, fill: '#1677ff' },
        },
        {
          type: 'line' as const,
          style: { stroke: '#1677ff', lineWidth: 2 },
        },
        {
          type: 'point' as const,
          style: { fill: '#1677ff', r: 3 },
        },
      ],
    }),
    [trendQuery.data],
  );

  const logSummarySpec = useMemo(
    () => ({
      type: 'interval' as const,
      data: logSummaryQuery.data ?? [],
      encode: { x: 'logType', y: 'count', color: 'logType' },
      scale: { y: { nice: true } },
      legend: false as const,
      axis: {
        x: { title: false },
        y: { title: '日志条数' },
      },
      style: { radiusTopLeft: 6, radiusTopRight: 6 },
    }),
    [logSummaryQuery.data],
  );

  const isRefreshing = statsQuery.isFetching || trendQuery.isFetching || logSummaryQuery.isFetching;

  const kpiSkeleton = (
    <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
      <StatCard title="用户总数" value={0} loading />
      <StatCard title="当前在线会话" value={0} loading />
      <StatCard title="今日登录次数" value={0} loading />
      <StatCard title="启用角色" value={0} loading />
    </div>
  );

  return (
    <PageContainer
      title="中台运行总览"
      subtitle={`当前租户上下文：${tenantId} · 数据接口对齐 eagle-system-service /system/dashboard/*`}
      badge="本地模块 @eagle/module-system"
      extra={
        <Button
          icon={<ReloadOutlined />}
          onClick={() => {
            void statsQuery.refetch();
            void trendQuery.refetch();
            void logSummaryQuery.refetch();
          }}
          loading={isRefreshing}
        >
          刷新指标
        </Button>
      }
    >
      <QueryState
        loading={statsQuery.isLoading}
        error={statsQuery.error}
        onRetry={() => void statsQuery.refetch()}
        skeleton={kpiSkeleton}
      >
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <StatCard
            title="用户总数"
            value={stats?.userCount ?? 0}
            unit="人"
            icon={<TeamOutlined />}
            extra={<StatusBadge tone="info" label={`近7日 +${stats?.userCountLast7Days ?? 0}`} />}
            footer="当前租户有效用户档案"
          />

          <StatCard
            title="当前在线会话"
            value={stats?.onlineUserCount ?? 0}
            unit="人"
            icon={<ThunderboltOutlined />}
            extra={<StatusBadge tone="success" label="实时活跃" pulse />}
            footer="OAuth2 / STOMP 在线连接"
          />

          <StatCard
            title="今日登录次数"
            value={stats?.todayLoginCount ?? 0}
            unit="次"
            icon={<LoginOutlined />}
            trend={{
              value: `${Math.abs(loginDelta).toFixed(1)}%`,
              direction: loginDelta > 0 ? 'up' : loginDelta < 0 ? 'down' : 'flat',
              sentiment: loginDelta > 0 ? 'positive' : loginDelta < 0 ? 'negative' : 'neutral',
              label: '较昨日',
            }}
            footer="认证网关签发统计"
          />

          <StatCard
            title="启用角色 / 角色总数"
            value={`${stats?.roleEnabledCount ?? 0} / ${stats?.roleCount ?? 0}`}
            icon={<SafetyCertificateOutlined />}
            extra={
              <StatusBadge
                tone={exceptionCount > 0 ? 'danger' : 'success'}
                label={`异常 ${exceptionCount}`}
              />
            }
            footer="今日系统审计异常数"
          />
        </div>
      </QueryState>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        <div className="min-w-0 lg:col-span-7">
          <Card
            title="近 7 日登录活跃趋势"
            extra={<StatusBadge tone="info" label="AntV G2 v5" variant="dot" />}
          >
            <QueryState error={trendQuery.error} onRetry={() => void trendQuery.refetch()}>
              <EagleChart
                spec={loginTrendSpec}
                height={264}
                loading={trendQuery.isLoading}
                empty={(trendQuery.data?.length ?? 0) === 0}
              />
            </QueryState>
          </Card>
        </div>

        <div className="min-w-0 lg:col-span-5">
          <Card
            title="今日审计与日志分布"
            extra={<StatusBadge tone="neutral" label="按类型统计" variant="dot" />}
          >
            <QueryState
              error={logSummaryQuery.error}
              onRetry={() => void logSummaryQuery.refetch()}
            >
              <EagleChart
                spec={logSummarySpec}
                height={264}
                loading={logSummaryQuery.isLoading}
                empty={(logSummaryQuery.data?.length ?? 0) === 0}
              />
            </QueryState>
          </Card>
        </div>
      </div>
    </PageContainer>
  );
}
