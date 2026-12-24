import { ApartmentOutlined } from '@ant-design/icons';
import { tenantApi } from '@eagle/api-sdk';
import { useAuthStore, useLocaleStore } from '@eagle/core';
import { useQuery } from '@tanstack/react-query';
import { App, Select } from 'antd';
import { useEffect, useState } from 'react';

export function TenantSwitcher() {
  const { message } = App.useApp();
  const t = useLocaleStore((s) => s.t);
  const authenticated = useAuthStore((s) => s.authenticated);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);
  const currentTenantId = useAuthStore((s) => s.user?.tenantId ?? undefined);
  const setTenants = useAuthStore((s) => s.setTenants);
  const switchTenant = useAuthStore((s) => s.switchTenant);
  const [loading, setLoading] = useState(false);

  const tenantsQuery = useQuery({
    queryKey: ['shell', 'my-tenants', currentTenantId],
    queryFn: ({ signal }) => tenantApi.listMyTenants(signal),
    enabled: authenticated && tenantEnabled,
  });

  useEffect(() => {
    if (tenantsQuery.data) {
      setTenants(tenantsQuery.data);
    }
  }, [tenantsQuery.data, setTenants]);

  if (!tenantEnabled) {
    return null;
  }

  const handleChange = async (tenantId: string) => {
    if (tenantId === currentTenantId) {
      return;
    }
    setLoading(true);
    try {
      await switchTenant(tenantId);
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
      className="w-36 shrink-0 sm:w-44"
      placeholder="选择租户"
      options={(tenantsQuery.data ?? []).map((item) => ({
        value: item.tenantId,
        label: item.name,
      }))}
    />
  );
}
