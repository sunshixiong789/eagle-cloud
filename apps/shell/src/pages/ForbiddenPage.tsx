import { useLocaleStore } from '@eagle/core';
import { Button, Result } from 'antd';
import { useNavigate } from 'react-router';

export function ForbiddenPage() {
  const navigate = useNavigate();
  const t = useLocaleStore((s) => s.t);
  return (
    <div className="flex min-h-[60vh] items-center justify-center p-6">
      <Result
        status="403"
        title={t('app.forbidden.title')}
        subTitle={t('app.forbidden.subtitle')}
        extra={
          <Button type="primary" onClick={() => void navigate('/system/dashboard')}>
            返回工作台
          </Button>
        }
      />
    </div>
  );
}

export function NotFoundPage() {
  const navigate = useNavigate();
  const t = useLocaleStore((s) => s.t);
  return (
    <div className="flex min-h-[60vh] items-center justify-center p-6">
      <Result
        status="404"
        title={t('app.notFound.title')}
        subTitle={t('app.notFound.subtitle')}
        extra={
          <Button type="primary" onClick={() => void navigate('/system/dashboard')}>
            返回工作台
          </Button>
        }
      />
    </div>
  );
}
