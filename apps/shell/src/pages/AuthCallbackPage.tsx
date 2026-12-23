import { useAuthStore } from '@eagle/core';
import { Button, Result, Spin } from 'antd';
import { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router';

export function AuthCallbackPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const handlePkceCallback = useAuthStore((s) => s.handlePkceCallback);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const code = searchParams.get('code');
    const state = searchParams.get('state');
    const oauthError = searchParams.get('error_description') ?? searchParams.get('error');

    if (oauthError) {
      setErrorMessage(oauthError);
      return;
    }

    if (!code) {
      setErrorMessage('回调缺少授权码 code');
      return;
    }

    handlePkceCallback(code, state)
      .then(() => {
        if (!cancelled) {
          void navigate('/system/dashboard', { replace: true });
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setErrorMessage(err instanceof Error ? err.message : 'OAuth2 换票失败');
        }
      });

    return () => {
      cancelled = true;
    };
  }, [searchParams, handlePkceCallback, navigate]);

  if (errorMessage) {
    return (
      <div className="flex min-h-screen items-center justify-center p-6">
        <Result
          status="error"
          title="OAuth2 PKCE 授权回调失败"
          subTitle={errorMessage}
          extra={
            <Button type="primary" onClick={() => void navigate('/login', { replace: true })}>
              返回登录页
            </Button>
          }
        />
      </div>
    );
  }

  return (
    <div className="flex min-h-screen items-center justify-center">
      <Spin size="large" description="正在校验 PKCE 并换取访问令牌..." />
    </div>
  );
}
