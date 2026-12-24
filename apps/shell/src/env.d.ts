/// <reference types="@rsbuild/core/types" />

interface ImportMetaEnv {
  readonly PUBLIC_GATEWAY_URL?: string;
  readonly PUBLIC_OAUTH_CLIENT_ID?: string;
  readonly PUBLIC_OAUTH_REDIRECT_URI?: string;
  readonly PUBLIC_OAUTH_POST_LOGOUT_REDIRECT_URI?: string;
  readonly PUBLIC_TENANT_ENABLED?: string;
  readonly PUBLIC_ENABLE_MOCK?: string;
  readonly PUBLIC_ENABLE_REMOTE_MF?: string;
  readonly PUBLIC_OPS_REMOTE_ENTRY?: string;
  readonly PUBLIC_ENABLE_AI?: string;
  readonly PUBLIC_AI_ENDPOINT?: string;
  readonly PUBLIC_TELEMETRY_ENDPOINT?: string;
  readonly PUBLIC_ALLOWED_REMOTE_ORIGINS?: string;
  readonly PUBLIC_APP_RELEASE?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv & {
    readonly DEV: boolean;
    readonly PROD: boolean;
    readonly MODE: string;
  };
}
