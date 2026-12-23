import { ApartmentOutlined } from '@ant-design/icons';
import { tenantApi } from '@eagle/api-sdk';
import { eagleEventBus, useAuthStore, useLocaleStore } from '@eagle/core';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Select } from 'antd';
import { useEffect, useState } from 'react';

export function TenantSwitcher() {
  const { message } = App.useApp();
  const t = useLocaleStore((s) => s.t);
  const queryClient = useQueryClient();
  const authenticated = useAuthStore((s) => s.authenticated);
  const currentTenantId = useAuthStore((s) => s.user?.tenantId ?? undefined);
  const setTenants = useAuthStore((s) => s.setTenants);
  const switchTenant = useAuthStore((s) => s.switchTenant);
  const [loading, setLoading] = useState(false);

  const tenantsQuery = useQuery({
    queryKey: ['shell', 'my-tenants', currentTenantId],
    queryFn: () => tenantApi.listMyTenants(),
    enabled: authenticated,
  });

  useEffect(() => {
    if (tenantsQuery.data) {
      setTenants(tenantsQuery.data);
    }
  }, [tenantsQuery.data, setTenants]);

  const handleChange = async (tenantId: string) => {
    if (tenantId === currentTenantId) {
      return;
    }
    setLoading(true);
    try {
      await switchTenant(tenantId);
      eagleEventBus.emit('tenant:switched', { tenantId });
      await queryClient.invalidateQueries();
      message.success(t('app.tenant.switchSuccess'));
    } catch (error) {
      message.error(error instanceof Error ? error.message : '租户切换失败');
    } finally {
      setLoading(false);
    }
  };

  return (
    <Select
      size="small"
      loading={tenantsQuery.isLoading || loading}
      value={currentTenantId}
      onChange={(val) => void handleChange(val)}
      suffix={<ApartmentOutlined />}
      className="min-w-44"
      placeholder="选择租户"
      options={(tenantsQuery.data ?? []).map((item) => ({
        value: item.tenantId,
        label: item.name,
      }))}
    />
  );
}
