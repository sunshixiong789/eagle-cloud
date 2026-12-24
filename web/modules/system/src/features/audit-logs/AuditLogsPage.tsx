import {
  ExclamationCircleOutlined,
  EyeOutlined,
  LoginOutlined,
  ReloadOutlined,
  SearchOutlined,
  TeamOutlined,
} from '@ant-design/icons';
import { type LoginLogItemResponse, type LogResponse, logApi } from '@eagle/api-sdk';
import { toSpringPageQuery, useAuthStore } from '@eagle/core';
import {
  CopyableText,
  EagleTable,
  FilterBar,
  FormDrawer,
  PageContainer,
  QueryState,
  RowActions,
  StatCard,
  StatusBadge,
  type StatusTone,
  useTableQueryState,
} from '@eagle/ui';
import { EagleChart } from '@eagle/ui/chart';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Button, Card, Descriptions, Input, Select, Space, Tabs, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useMemo, useState } from 'react';

const OP_DEFAULT_FILTERS = { logType: '', status: '', username: '' };
const LOGIN_DEFAULT_FILTERS = { status: '' };

function logTypeTone(type: string): StatusTone {
  if (type === 'EXCEPTION') return 'danger';
  if (type === 'AUDIT') return 'warning';
  if (type === 'LOGIN') return 'success';
  return 'info';
}

export function AuditLogsPage() {
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');

  const opState = useTableQueryState({
    defaultFilters: OP_DEFAULT_FILTERS,
    paramPrefix: 'op_',
  });
  const loginState = useTableQueryState({
    defaultFilters: LOGIN_DEFAULT_FILTERS,
    paramPrefix: 'login_',
  });

  const [usernameInput, setUsernameInput] = useState(opState.filters.username ?? '');
  const [detailLog, setDetailLog] = useState<LogResponse | null>(null);

  useEffect(() => {
    setUsernameInput(opState.filters.username ?? '');
  }, [opState.filters.username]);

  const appliedLogType = opState.filters.logType || undefined;
  const appliedLogStatus = opState.filters.status || undefined;
  const appliedUsername = opState.filters.username || undefined;
  const appliedLoginStatus = loginState.filters.status || undefined;

  const opLogsQuery = useQuery({
    queryKey: [
      'system',
      'logs',
      tenantId,
      opState.page,
      opState.pageSize,
      appliedLogType,
      appliedLogStatus,
      appliedUsername,
    ],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      logApi.queryLogs(
        {
          ...toSpringPageQuery(opState.page, opState.pageSize, 'createTime,desc'),
          logType: appliedLogType,
          status: appliedLogStatus,
          username: appliedUsername,
        },
        signal,
      ),
  });

  const loginLogsQuery = useQuery({
    queryKey: [
      'system',
      'login-logs',
      tenantId,
      loginState.page,
      loginState.pageSize,
      appliedLoginStatus,
    ],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      logApi.queryLoginLogs(
        {
          ...toSpringPageQuery(loginState.page, loginState.pageSize, 'createTime,desc'),
          status: appliedLoginStatus,
        },
        signal,
      ),
  });

  const loginChartSpec = useMemo(() => {
    const total = loginLogsQuery.data?.todayTotal ?? 0;
    const fail = loginLogsQuery.data?.todayFail ?? 0;
    const success = Math.max(0, total - fail);
    return {
      type: 'interval' as const,
      data: [
        { category: '登录成功', count: success },
        { category: '登录失败', count: fail },
      ],
      encode: { x: 'category', y: 'count', color: 'category' },
      scale: { y: { nice: true } },
      legend: false as const,
      style: { radiusTopLeft: 6, radiusTopRight: 6 },
    };
  }, [loginLogsQuery.data]);

  const opColumns: ColumnsType<LogResponse> = [
    {
      title: '类型',
      dataIndex: 'logType',
      width: 124,
      render: (type: string) => <StatusBadge tone={logTypeTone(type)} label={type} />,
    },
    { title: '操作标题', dataIndex: 'title' },
    {
      title: '接口路径',
      key: 'uri',
      width: 248,
      render: (_, row) => (
        <Space size={6}>
          <Tag className="m-0 font-mono text-xs">{row.method ?? '-'}</Tag>
          {row.requestUri ? (
            <CopyableText value={row.requestUri} maxWidthClassName="max-w-40" />
          ) : (
            <span className="text-xs text-eagle-muted">-</span>
          )}
        </Space>
      ),
    },
    { title: '操作人', dataIndex: 'username', width: 120, render: (v: string | null) => v ?? '-' },
    {
      title: '耗时',
      dataIndex: 'time',
      width: 88,
      render: (ms: number | null) => (
        <span className="eagle-tabular-nums text-xs">{ms != null ? `${ms} ms` : '-'}</span>
      ),
    },
    {
      title: '结果',
      dataIndex: 'status',
      width: 108,
      render: (status: string) => (
        <StatusBadge tone={status === 'SUCCESS' ? 'success' : 'danger'} label={status} />
      ),
    },
    {
      title: '时间',
      dataIndex: 'createTime',
      width: 168,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '详情',
      key: 'detail',
      fixed: 'end',
      width: 92,
      render: (_, row) => (
        <RowActions
          items={[
            {
              key: 'view',
              label: '查看',
              icon: <EyeOutlined />,
              onClick: () => setDetailLog(row),
            },
          ]}
        />
      ),
    },
  ];

  const loginColumns: ColumnsType<LoginLogItemResponse> = [
    { title: '用户名', dataIndex: 'username', render: (v: string | null) => v ?? '-' },
    {
      title: 'IP 地址',
      dataIndex: 'ip',
      render: (v: string | null) => (v ? <CopyableText value={v} /> : '-'),
    },
    { title: '浏览器 / 系统', key: 'ua', render: (_, r) => `${r.browser} · ${r.os}` },
    {
      title: '结果',
      dataIndex: 'status',
      width: 108,
      render: (status: string) => (
        <StatusBadge tone={status === 'SUCCESS' ? 'success' : 'danger'} label={status} />
      ),
    },
    {
      title: '失败原因',
      dataIndex: 'failReason',
      render: (v: string | null) => (
        <span className={v ? 'text-xs text-eagle-danger' : 'text-xs text-eagle-muted'}>
          {v ?? '-'}
        </span>
      ),
    },
    {
      title: '登录时间',
      dataIndex: 'loginTime',
      width: 168,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
  ];

  const todayFail = loginLogsQuery.data?.todayFail ?? 0;

  return (
    <PageContainer
      title="审计与登录日志中心"
      subtitle="对齐 eagle-system-service /system/logs/query 与 /system/monitor/login-logs"
      badge="log"
    >
      <Tabs
        items={[
          {
            key: 'operation',
            label: '操作与审计日志',
            children: (
              <div className="flex flex-col gap-4">
                <FilterBar
                  onSearch={() => opState.setFilters({ username: usernameInput.trim() })}
                  onReset={() => {
                    setUsernameInput('');
                    opState.reset();
                  }}
                  loading={opLogsQuery.isFetching}
                  hasActiveFilters={opState.hasActiveFilters}
                >
                  <Select
                    allowClear
                    placeholder="日志类型"
                    className="w-36"
                    value={appliedLogType}
                    onChange={(v) => opState.setFilters({ logType: v ?? '' })}
                    options={[
                      { value: 'OPERATION', label: 'OPERATION' },
                      { value: 'AUDIT', label: 'AUDIT' },
                      { value: 'LOGIN', label: 'LOGIN' },
                      { value: 'EXCEPTION', label: 'EXCEPTION' },
                    ]}
                  />
                  <Select
                    allowClear
                    placeholder="执行状态"
                    className="w-32"
                    value={appliedLogStatus}
                    onChange={(v) => opState.setFilters({ status: v ?? '' })}
                    options={[
                      { value: 'SUCCESS', label: 'SUCCESS' },
                      { value: 'FAILURE', label: 'FAILURE' },
                    ]}
                  />
                  <Input
                    allowClear
                    placeholder="按用户名筛选"
                    prefix={<SearchOutlined className="text-eagle-muted" />}
                    className="w-52"
                    value={usernameInput}
                    onChange={(e) => {
                      const next = e.target.value;
                      setUsernameInput(next);
                      if (next === '' && appliedUsername) {
                        opState.setFilters({ username: '' });
                      }
                    }}
                  />
                </FilterBar>

                <QueryState error={opLogsQuery.error} onRetry={() => void opLogsQuery.refetch()}>
                  <EagleTable<LogResponse>
                    panel
                    rowKey="id"
                    columns={opColumns}
                    pageData={opLogsQuery.data}
                    loading={opLogsQuery.isLoading}
                    onPageChange={(nextPage, nextSize) => {
                      opState.setPagination(nextPage, nextSize);
                    }}
                    toolbarLeft={
                      <span className="eagle-tabular-nums font-medium text-eagle-text">
                        共 {opLogsQuery.data?.totalElements ?? 0} 条日志记录
                      </span>
                    }
                    toolbarRight={
                      <Button
                        size="small"
                        icon={<ReloadOutlined />}
                        onClick={() => void opLogsQuery.refetch()}
                        loading={opLogsQuery.isFetching}
                      >
                        刷新
                      </Button>
                    }
                  />
                </QueryState>
              </div>
            ),
          },
          {
            key: 'login',
            label: '登录日志与统计',
            children: (
              <div className="flex flex-col gap-4">
                <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
                  <StatCard
                    title="今日登录总数"
                    value={loginLogsQuery.data?.todayTotal ?? 0}
                    unit="次"
                    icon={<LoginOutlined />}
                    loading={loginLogsQuery.isLoading}
                    footer="当日认证请求累计"
                  />
                  <StatCard
                    title="今日登录失败"
                    value={todayFail}
                    unit="次"
                    icon={<ExclamationCircleOutlined />}
                    loading={loginLogsQuery.isLoading}
                    extra={
                      <StatusBadge
                        tone={todayFail > 0 ? 'danger' : 'success'}
                        label={todayFail > 0 ? '需关注' : '正常'}
                      />
                    }
                    footer="含密码错误、黑名单与冻结拦截"
                  />
                  <StatCard
                    title="今日活跃独立用户"
                    value={loginLogsQuery.data?.todayUniqueUsers ?? 0}
                    unit="人"
                    icon={<TeamOutlined />}
                    loading={loginLogsQuery.isLoading}
                    footer="按账号去重统计"
                  />
                </div>

                <Card
                  title="今日登录成功/失败分布"
                  extra={<StatusBadge tone="info" label="AntV G2 v5" variant="dot" />}
                >
                  <QueryState
                    error={loginLogsQuery.error}
                    onRetry={() => void loginLogsQuery.refetch()}
                  >
                    <EagleChart
                      spec={loginChartSpec}
                      height={200}
                      loading={loginLogsQuery.isLoading}
                    />
                  </QueryState>
                </Card>

                <FilterBar
                  onReset={() => loginState.reset()}
                  loading={loginLogsQuery.isFetching}
                  hasActiveFilters={loginState.hasActiveFilters}
                >
                  <Select
                    allowClear
                    placeholder="按登录结果筛选"
                    className="w-44"
                    value={appliedLoginStatus}
                    onChange={(v) => loginState.setFilters({ status: v ?? '' })}
                    options={[
                      { value: 'SUCCESS', label: 'SUCCESS' },
                      { value: 'FAIL', label: 'FAIL' },
                    ]}
                  />
                </FilterBar>

                <QueryState
                  error={loginLogsQuery.error}
                  onRetry={() => void loginLogsQuery.refetch()}
                >
                  <EagleTable<LoginLogItemResponse>
                    panel
                    rowKey="id"
                    columns={loginColumns}
                    pageData={loginLogsQuery.data?.page}
                    loading={loginLogsQuery.isLoading}
                    onPageChange={(nextPage, nextSize) => {
                      loginState.setPagination(nextPage, nextSize);
                    }}
                    toolbarLeft={
                      <span className="eagle-tabular-nums font-medium text-eagle-text">
                        共 {loginLogsQuery.data?.page.totalElements ?? 0} 条登录日志
                      </span>
                    }
                    toolbarRight={
                      <Button
                        size="small"
                        icon={<ReloadOutlined />}
                        onClick={() => void loginLogsQuery.refetch()}
                        loading={loginLogsQuery.isFetching}
                      >
                        刷新
                      </Button>
                    }
                  />
                </QueryState>
              </div>
            ),
          },
        ]}
      />

      <FormDrawer
        title={`日志详情 #${detailLog?.id ?? ''}`}
        subtitle={
          detailLog ? `${detailLog.serviceId ?? 'system'} · ${detailLog.createTime}` : undefined
        }
        size="lg"
        open={!!detailLog}
        onClose={() => setDetailLog(null)}
        footer={null}
      >
        {detailLog ? (
          <Descriptions column={1} bordered size="small">
            <Descriptions.Item label="类型 / 状态">
              <Space size={8}>
                <StatusBadge tone={logTypeTone(detailLog.logType)} label={detailLog.logType} />
                <StatusBadge
                  tone={detailLog.status === 'SUCCESS' ? 'success' : 'danger'}
                  label={detailLog.status}
                />
              </Space>
            </Descriptions.Item>
            <Descriptions.Item label="所属服务">{detailLog.serviceId ?? '-'}</Descriptions.Item>
            <Descriptions.Item label="请求路径">
              <Space size={6}>
                <Tag className="m-0 font-mono text-xs">{detailLog.method ?? '-'}</Tag>
                {detailLog.requestUri ? <CopyableText value={detailLog.requestUri} /> : '-'}
              </Space>
            </Descriptions.Item>
            <Descriptions.Item label="操作人 / IP">
              {detailLog.username ?? '-'} · {detailLog.remoteAddr ?? '-'}
            </Descriptions.Item>
            <Descriptions.Item label="耗时">
              <span className="eagle-tabular-nums">{detailLog.time ?? 0} ms</span>
            </Descriptions.Item>
            <Descriptions.Item label="请求参数">
              <pre className="m-0 max-h-40 overflow-auto rounded-lg bg-eagle-subtle p-2 font-mono text-xs">
                {detailLog.params ?? '-'}
              </pre>
            </Descriptions.Item>
            <Descriptions.Item label="响应摘要">
              <pre className="m-0 max-h-40 overflow-auto rounded-lg bg-eagle-subtle p-2 font-mono text-xs">
                {detailLog.result ?? '-'}
              </pre>
            </Descriptions.Item>
            {detailLog.exception ? (
              <Descriptions.Item label="异常信息">
                <pre className="m-0 max-h-48 overflow-auto rounded-lg bg-eagle-subtle p-2 font-mono text-xs text-eagle-danger">
                  {detailLog.exception}
                </pre>
              </Descriptions.Item>
            ) : null}
          </Descriptions>
        ) : null}
      </FormDrawer>
    </PageContainer>
  );
}
