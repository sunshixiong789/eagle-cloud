import { KeyOutlined, SaveOutlined, UserOutlined } from '@ant-design/icons';
import { accountApi, type UpdateProfileRequest, userApi } from '@eagle/api-sdk';
import { useAuthStore, z } from '@eagle/core';
import {
  CopyableText,
  createContractZodRules,
  createZodFieldRules,
  formatApiError,
  PageContainer,
  QueryState,
  StatusBadge,
} from '@eagle/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App as AntdApp, Button, Card, Descriptions, Form, Input, Space, Tag } from 'antd';
import { useEffect } from 'react';

const profileRules = createContractZodRules<UpdateProfileRequest>()({
  name: z.string().min(1, '请输入姓名').max(64),
  nickname: z.string().max(64).optional(),
  email: z
    .string()
    .optional()
    .refine((v) => !v || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v), '请输入有效邮箱'),
});

const passwordRules = createZodFieldRules({
  newPassword: z.string().min(6, '新密码长度至少 6 位').max(128),
  confirmPassword: z.string().min(6, '请再次输入新密码'),
});

export function ProfilePage() {
  const { message } = AntdApp.useApp();
  const queryClient = useQueryClient();
  const authUser = useAuthStore((s) => s.user);

  const [profileForm] = Form.useForm<UpdateProfileRequest>();
  const [passwordForm] = Form.useForm<{ newPassword: string; confirmPassword: string }>();

  const meQuery = useQuery({
    queryKey: ['system', 'users', 'me', authUser?.id],
    queryFn: ({ signal }) => userApi.getMe(signal),
  });

  useEffect(() => {
    if (meQuery.data) {
      profileForm.setFieldsValue({
        name: meQuery.data.name ?? '',
        nickname: meQuery.data.nickname ?? '',
        email: meQuery.data.email ?? '',
        avatar: meQuery.data.avatar ?? '',
      });
    }
  }, [meQuery.data, profileForm]);

  const updateProfileMutation = useMutation({
    mutationFn: (values: UpdateProfileRequest) => userApi.updateMe(values),
    onSuccess: () => {
      void message.success('个人档案已更新');
      void queryClient.invalidateQueries({ queryKey: ['system', 'users', 'me'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const changePasswordMutation = useMutation({
    mutationFn: async (values: { newPassword: string; confirmPassword: string }) => {
      if (values.newPassword !== values.confirmPassword) {
        throw new Error('两次输入的新密码不一致');
      }
      const accountId = meQuery.data?.accountId ?? authUser?.id;
      if (!accountId) {
        throw new Error('无法识别当前账号 ID');
      }
      await accountApi.changePassword(accountId, values.newPassword);
    },
    onSuccess: () => {
      void message.success('密码修改成功，请妥善保管新密码');
      passwordForm.resetFields();
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  return (
    <PageContainer
      title="个人中心与安全设置"
      subtitle="对接 /system/users/me 个人档案与 eagle-auth-service /accounts/{accountId}/password 凭据安全"
      badge="profile"
    >
      <QueryState
        loading={meQuery.isLoading}
        error={meQuery.error}
        onRetry={() => void meQuery.refetch()}
      >
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <Card
            title={
              <Space size={8}>
                <UserOutlined className="text-eagle-brand" />
                <span>个人资料</span>
              </Space>
            }
          >
            <Descriptions size="small" column={1} className="mb-4">
              <Descriptions.Item label="登录用户名">
                <CopyableText value={meQuery.data?.username ?? authUser?.username ?? '-'} />
              </Descriptions.Item>
              <Descriptions.Item label="绑定租户">
                <StatusBadge tone="info" label={authUser?.tenantId ?? 'default'} />
              </Descriptions.Item>
              <Descriptions.Item label="当前令牌角色">
                <Space wrap size={[4, 4]}>
                  {(authUser?.roles ?? []).map((r) => (
                    <Tag key={r} className="m-0">
                      {r}
                    </Tag>
                  ))}
                </Space>
              </Descriptions.Item>
            </Descriptions>

            <Form<UpdateProfileRequest>
              form={profileForm}
              layout="vertical"
              onFinish={(values) => updateProfileMutation.mutate(values)}
            >
              <Form.Item name="name" label="真实姓名" rules={profileRules.name}>
                <Input />
              </Form.Item>
              <Form.Item name="nickname" label="昵称" rules={profileRules.nickname}>
                <Input />
              </Form.Item>
              <Form.Item name="email" label="联系邮箱" rules={profileRules.email}>
                <Input />
              </Form.Item>
              <Button
                type="primary"
                htmlType="submit"
                icon={<SaveOutlined />}
                loading={updateProfileMutation.isPending}
              >
                保存资料
              </Button>
            </Form>
          </Card>

          <Card
            title={
              <Space size={8}>
                <KeyOutlined className="text-eagle-warning" />
                <span>修改登录密码</span>
              </Space>
            }
            extra={<StatusBadge tone="warning" label="高危凭据" variant="dot" />}
          >
            <Form
              form={passwordForm}
              layout="vertical"
              onFinish={(values) => changePasswordMutation.mutate(values)}
            >
              <Form.Item name="newPassword" label="新密码" rules={passwordRules.newPassword}>
                <Input.Password placeholder="至少 6 位字符" autoComplete="new-password" />
              </Form.Item>
              <Form.Item
                name="confirmPassword"
                label="确认新密码"
                rules={passwordRules.confirmPassword}
              >
                <Input.Password placeholder="再次输入新密码" autoComplete="new-password" />
              </Form.Item>
              <Button
                danger
                htmlType="submit"
                icon={<KeyOutlined />}
                loading={changePasswordMutation.isPending}
              >
                更新密码
              </Button>
            </Form>
          </Card>
        </div>
      </QueryState>
    </PageContainer>
  );
}
