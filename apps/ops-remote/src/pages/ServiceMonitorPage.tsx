import { CloudServerOutlined, ReloadOutlined } from '@ant-design/icons';
import { monitorApi, type ServiceStatusResponse } from '@eagle/api-sdk';
import { CopyableText, formatBytes, PageContainer, QueryState, StatusBadge } from '@eagle/ui';
import { useQuery } from '@tanstack/react-query';
import { Button, Card, Progress, Typography } from 'antd';

export function ServiceMonitorPage() {
  const query = useQuery({
    queryKey: ['ops', 'monitor', 'services'],
    queryFn: () => monitorApi.listServices(),
  });

  return (
    <PageContainer
      title="微服务健康监控"
      subtitle="对接 GET /system/monitor/services（Consul 实例探测 + Actuator CPU/JVM 指标）"
      badge="MF 2.0 远程可拆分模块 ops_remote"
      extra={
        <Button
          icon={<ReloadOutlined />}
          onClick={() => void query.refetch()}
          loading={query.isFetching}
        >
          探测刷新
        </Button>
      }
    >
      <QueryState
        loading={query.isLoading}
        error={query.error}
        onRetry={() => void query.refetch()}
        empty={!query.isLoading && (query.data?.length ?? 0) === 0}
        emptyDescription="暂未探测到已注册的微服务实例"
      >
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
          {(query.data ?? []).map((svc: ServiceStatusResponse) => {
            const cpuPct = svc.cpuUsage !== null ? Math.round(svc.cpuUsage * 100) : 0;
            const memPct =
              svc.memUsed && svc.memMax ? Math.round((svc.memUsed / svc.memMax) * 100) : 0;
            const isUp = svc.status === 'UP';
            return (
              <Card
                key={svc.serviceId}
                title={
                  <div className="flex items-center justify-between gap-2">
                    <span className="flex items-center gap-2 truncate">
                      <CloudServerOutlined className="text-eagle-brand" />
                      <span className="truncate">{svc.displayName}</span>
                    </span>
                    <StatusBadge
                      tone={isUp ? 'success' : 'danger'}
                      label={svc.status}
                      pulse={isUp}
                    />
                  </div>
                }
              >
                <div className="flex flex-col gap-3">
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <Typography.Text type="secondary">Consul Service ID</Typography.Text>
                    <CopyableText value={svc.serviceId} />
                  </div>
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <Typography.Text type="secondary">健康实例数</Typography.Text>
                    <StatusBadge tone="info" label={`${svc.healthyCount} 实例`} />
                  </div>
                  <div>
                    <div className="mb-1 flex justify-between text-xs">
                      <span className="text-eagle-muted">CPU 使用率</span>
                      <span className="eagle-tabular-nums font-mono text-eagle-text">
                        {cpuPct}%
                      </span>
                    </div>
                    <Progress
                      percent={cpuPct}
                      size="small"
                      showInfo={false}
                      status={cpuPct > 85 ? 'exception' : 'normal'}
                    />
                  </div>
                  <div>
                    <div className="mb-1 flex justify-between text-xs">
                      <span className="text-eagle-muted">JVM 内存</span>
                      <span className="eagle-tabular-nums font-mono text-eagle-text">
                        {formatBytes(svc.memUsed, 0)} / {formatBytes(svc.memMax, 0)}
                      </span>
                    </div>
                    <Progress
                      percent={memPct}
                      size="small"
                      showInfo={false}
                      status={memPct > 80 ? 'exception' : 'success'}
                    />
                  </div>
                </div>
              </Card>
            );
          })}
        </div>
      </QueryState>
    </PageContainer>
  );
}
