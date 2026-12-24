import {
  ExperimentOutlined,
  LockOutlined,
  MobileOutlined,
  SafetyOutlined,
} from '@ant-design/icons';
import { smsApi } from '@eagle/api-sdk';
import { getRuntimeConfig, useAuthStore } from '@eagle/core';
import { formatApiError } from '@eagle/ui';
import {
  Alert,
  App,
  Button,
  Card,
  Divider,
  Form,
  Input,
  Segmented,
  Space,
  Tabs,
  Tag,
  Typography,
} from 'antd';
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';

export function LoginPage() {
  const { message } = App.useApp();
  const navigate = useNavigate();
  const loginWithPkce = useAuthStore((s) => s.loginWithPkce);
  const loginWithSms = useAuthStore((s) => s.loginWithSms);
  const loginAsDevMock = useAuthStore((s) => s.loginAsDevMock);
  const enableMock = getRuntimeConfig().enableMock;

  const [mockRole, setMockRole] = useState<'super_admin' | 'admin' | 'operator'>('super_admin');
  const [submitting, setSubmitting] = useState(false);
  const [pkceChecking, setPkceChecking] = useState(false);
  const [sendingSms, setSendingSms] = useState(false);
  const [smsCooldown, setSmsCooldown] = useState(0);
  const [smsForm] = Form.useForm<{ phone: string; code: string }>();

  useEffect(() => {
    if (smsCooldown <= 0) {
      return;
    }
    const timer = window.setTimeout(() => {
      setSmsCooldown((prev) => Math.max(0, prev - 1));
    }, 1000);
    return () => window.clearTimeout(timer);
  }, [smsCooldown]);

  const handleSendSmsCode = async () => {
    try {
      const { phone } = await smsForm.validateFields(['phone']);
      setSendingSms(true);
      await smsApi.sendCode(phone.trim());
      setSmsCooldown(60);
      void message.success('验证码已发送，请注意查收短信');
    } catch (err) {
      if (err && typeof err === 'object' && 'errorFields' in err) {
        return;
      }
      void message.error(formatApiError(err).description);
    } finally {
      setSendingSms(false);
    }
  };

  const handlePkceLogin = async () => {
    setPkceChecking(true);
    try {
      const controller = new AbortController();
      const timer = window.setTimeout(() => controller.abort(), 2000);
      const probe = await fetch('/.well-known/openid-configuration', {
        method: 'GET',
        signal: controller.signal,
      }).finally(() => window.clearTimeout(timer));

      if (!probe.ok) {
        throw new Error(`HTTP ${probe.status}`);
      }
      await loginWithPkce();
    } catch {
      void message.warning(
        '未检测到运行中的后端认证网关（:8080），请先启动 eagle-gateway-service / eagle-monolith-service，或直接点击下方「无需启动后端 · 一键体验中台底座」。',
        5,
      );
    } finally {
      setPkceChecking(false);
    }
  };

  const handleSmsLogin = async (values: { phone: string; code: string }) => {
    setSubmitting(true);
    try {
      await loginWithSms(values.phone, values.code);
      void message.success('短信登录成功');
      void navigate('/system/dashboard', { replace: true });
    } catch (err) {
      void message.error(err instanceof Error ? err.message : '短信登录失败');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="flex min-h-screen items-center justify-center bg-eagle-surface p-6">
      <Card className="w-full max-w-[464px] border-eagle-border shadow-sm">
        <div className="mb-6 flex flex-col items-center gap-2 text-center">
          <div className="flex h-12 w-12 items-center justify-center rounded-xl bg-eagle-brand text-xl font-bold text-white">
            E
          </div>
          <Typography.Title level={3} className="!mb-0">
            Eagle Cloud 中台底座
          </Typography.Title>
          <Typography.Text type="secondary" className="text-xs tracking-tight">
            Monorepo · Rsbuild · MF 2.0 · Ant Design v6 · Tailwind v4
          </Typography.Text>
        </div>

        <Tabs
          centered
          items={[
            {
              key: 'oauth',
              label: 'OAuth2 PKCE 登录',
              children: (
                <div className="flex flex-col gap-3 pt-2">
                  {enableMock ? (
                    <Alert
                      type="info"
                      showIcon
                      title="当前为前端 Dev Mock 模式：如需免后端直接预览，请点下方蓝色「一键体验」按钮。"
                    />
                  ) : null}
                  <Typography.Paragraph type="secondary" className="!mb-0 text-sm">
                    跳转至 <Typography.Text code>eagle-auth-service</Typography.Text>（
                    <Typography.Text code>client_id=eagleWeb</Typography.Text>，S256
                    PKCE）完成密码、短信或微信扫码统一认证。
                  </Typography.Paragraph>
                  <Button
                    type={enableMock ? 'default' : 'primary'}
                    size="large"
                    block
                    loading={pkceChecking}
                    icon={<SafetyOutlined />}
                    onClick={() => void handlePkceLogin()}
                  >
                    前往 Eagle Auth 统一登录
                  </Button>
                </div>
              ),
            },
            {
              key: 'sms',
              label: '短信验证码登录',
              children: (
                <Form
                  form={smsForm}
                  layout="vertical"
                  onFinish={(v) => void handleSmsLogin(v)}
                  className="pt-2"
                >
                  <Form.Item
                    name="phone"
                    label="手机号"
                    rules={[
                      { required: true, message: '请输入手机号' },
                      { pattern: /^1\d{10}$/, message: '请输入有效的 11 位手机号' },
                    ]}
                  >
                    <Input prefix={<MobileOutlined />} placeholder="13800001234" maxLength={11} />
                  </Form.Item>
                  <Form.Item
                    name="code"
                    label="验证码"
                    rules={[
                      { required: true, message: '请输入 6 位验证码' },
                      { pattern: /^\d{4,6}$/, message: '请输入 4-6 位数字验证码' },
                    ]}
                  >
                    <Space.Compact className="w-full">
                      <Input prefix={<LockOutlined />} placeholder="6 位短信验证码" maxLength={6} />
                      <Button
                        loading={sendingSms}
                        disabled={smsCooldown > 0}
                        onClick={() => void handleSendSmsCode()}
                      >
                        {smsCooldown > 0 ? `${smsCooldown}s 后重发` : '发送验证码'}
                      </Button>
                    </Space.Compact>
                  </Form.Item>
                  <Button type="primary" htmlType="submit" block loading={submitting}>
                    使用 grant_type=sms_code 登录
                  </Button>
                </Form>
              ),
            },
          ]}
        />

        {import.meta.env.DEV && enableMock ? (
          <>
            <Divider plain>
              <Tag color="orange" icon={<ExperimentOutlined />}>
                前端本地 Dev Mock 快捷入口
              </Tag>
            </Divider>

            <Space orientation="vertical" className="w-full" size={12}>
              <Segmented
                block
                value={mockRole}
                onChange={(val) => setMockRole(val as 'super_admin' | 'admin' | 'operator')}
                options={[
                  { label: '平台超管', value: 'super_admin' },
                  { label: '租户管理', value: 'admin' },
                  { label: '普通运营', value: 'operator' },
                ]}
              />
              <Button
                type="primary"
                size="large"
                block
                onClick={() => {
                  loginAsDevMock(mockRole);
                  void message.success(`已以 ${mockRole} 身份进入 Dev Mock 模式`);
                  void navigate('/system/dashboard', { replace: true });
                }}
              >
                无需启动后端 · 一键体验中台底座
              </Button>
            </Space>
          </>
        ) : null}
      </Card>
    </div>
  );
}
