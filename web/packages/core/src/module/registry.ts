import { createInstance } from '@module-federation/enhanced/runtime';
import { registerLocaleMessages } from '../store/locale-store';
import { eagleTelemetry } from '../telemetry/telemetry';
import type {
  AppModule,
  ModuleLoadFailure,
  ModuleMenuItem,
  ModuleRouteConfig,
  RemoteModuleDescriptor,
  ShellRuntimeContext,
} from './types';

type FederationInstance = ReturnType<typeof createInstance>;

export interface RegisterRemoteOptions {
  /** 远程模块加载超时上限（毫秒），默认 5000ms，防止远程挂起拖垮基座 */
  timeoutMs?: number;
  /** 允许加载远程 Entry 的 Origin 白名单（防供应链 XSS 篡改指向恶意域名） */
  allowedOrigins?: readonly string[];
  /** 是否强制校验来源白名单（生产环境默认为 true，仅放行同源或白名单 Origin） */
  enforceOriginPolicy?: boolean;
  /** 当前页面 Origin（默认取 window.location.origin，单测可显式注入） */
  currentOrigin?: string;
}

const DEFAULT_REMOTE_TIMEOUT_MS = 5_000;

function normalizeOrigin(origin: string): string | null {
  try {
    const parsed = new URL(origin);
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
      return null;
    }
    return parsed.origin;
  } catch {
    return null;
  }
}

/**
 * 校验 MF 2.0 远程入口 URL 是否合法且命中同源或白名单 Origin：
 * - 相对路径（以单斜杠 `/` 开头）视为同源，放行；
 * - 绝对路径仅允许 `http:` / `https:` 协议（拒绝 `javascript:` / `data:` 等危险协议）；
 * - 开启来源策略时，绝对 URL 的 origin 必须匹配当前 origin 或显式白名单。
 */
export function isAllowedRemoteEntry(
  entry: string,
  allowedOrigins: readonly string[] = [],
  currentOrigin?: string,
  enforceOriginPolicy = true,
): boolean {
  const trimmed = entry.trim();
  if (!trimmed) {
    return false;
  }
  if (trimmed.startsWith('/') && !trimmed.startsWith('//')) {
    return true;
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return false;
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return false;
  }

  if (!enforceOriginPolicy) {
    return true;
  }

  const normalizedAllowed = new Set<string>();
  const resolvedCurrent =
    currentOrigin ?? (typeof window !== 'undefined' ? window.location.origin : undefined);
  if (resolvedCurrent) {
    const cur = normalizeOrigin(resolvedCurrent);
    if (cur) {
      normalizedAllowed.add(cur);
    }
  }
  for (const item of allowedOrigins) {
    const norm = normalizeOrigin(item);
    if (norm) {
      normalizedAllowed.add(norm);
    }
  }

  return normalizedAllowed.has(parsed.origin);
}

function withTimeout<T>(promise: Promise<T>, timeoutMs: number, label: string): Promise<T> {
  if (timeoutMs <= 0) {
    return promise;
  }
  return new Promise<T>((resolve, reject) => {
    const timer = setTimeout(() => {
      reject(new Error(`Remote module "${label}" timed out after ${timeoutMs}ms`));
    }, timeoutMs);
    (timer as unknown as { unref?: () => void })?.unref?.();

    promise.then(
      (value) => {
        clearTimeout(timer);
        resolve(value);
      },
      (err: unknown) => {
        clearTimeout(timer);
        reject(err);
      },
    );
  });
}

/**
 * Eagle 中台模块注册中心：
 * - 统一管理本地 Monorepo 模块与 MF 2.0 远程动态模块
 * - 支持 subscribe / getVersion 供 React useSyncExternalStore 响应式感知远程模块异步挂载与降级
 * - 单个远程模块加载超时或失败仅记录降级信息，绝不阻塞主基座首屏
 */
export class EagleModuleRegistry {
  private readonly modules = new Map<string, AppModule>();
  private readonly failures: ModuleLoadFailure[] = [];
  private readonly listeners = new Set<() => void>();
  private version = 0;
  private mfInstance: FederationInstance | null = null;

  private notify(): void {
    this.version += 1;
    for (const listener of this.listeners) {
      listener();
    }
  }

  subscribe(listener: () => void): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  getVersion(): number {
    return this.version;
  }

  register(mod: AppModule, ctx?: ShellRuntimeContext): void {
    if (this.modules.has(mod.id)) {
      return;
    }
    this.modules.set(mod.id, mod);

    if (mod.locales) {
      if (mod.locales['zh-CN']) {
        registerLocaleMessages('zh-CN', mod.locales['zh-CN']);
      }
      if (mod.locales['en-US']) {
        registerLocaleMessages('en-US', mod.locales['en-US']);
      }
    }

    if (mod.setup && ctx) {
      mod.setup(ctx);
    }

    this.notify();
  }

  /**
   * 运行期通过 Module Federation 2.0 Manifest 协议动态装载远程模块。
   * 远程模块必须导出 `default` 或具名 `appModule`（满足 AppModule 契约）。
   */
  async registerRemote(
    descriptor: RemoteModuleDescriptor,
    ctx?: ShellRuntimeContext,
    options: RegisterRemoteOptions = {},
  ): Promise<AppModule | null> {
    const exposedPath = (descriptor.exposedModule ?? './module').replace(/^\.\//, '');
    const timeoutMs = options.timeoutMs ?? DEFAULT_REMOTE_TIMEOUT_MS;
    const enforcePolicy =
      options.enforceOriginPolicy ?? (options.allowedOrigins && options.allowedOrigins.length > 0);
    try {
      if (
        !isAllowedRemoteEntry(
          descriptor.entry,
          options.allowedOrigins,
          options.currentOrigin,
          Boolean(enforcePolicy),
        )
      ) {
        throw new Error(
          `Blocked untrusted remote entry "${descriptor.entry}" (not in same-origin or allowedRemoteOrigins allowlist)`,
        );
      }

      if (!this.mfInstance) {
        this.mfInstance = createInstance({
          name: 'eagle_shell_runtime',
          remotes: [],
        });
      }

      this.mfInstance.registerRemotes(
        [
          {
            name: descriptor.mfName,
            entry: descriptor.entry,
          },
        ],
        { force: false },
      );

      const loaded = await withTimeout(
        this.mfInstance.loadRemote<{
          default?: AppModule;
          appModule?: AppModule;
        }>(`${descriptor.mfName}/${exposedPath}`),
        timeoutMs,
        descriptor.mfName,
      );

      const mod = loaded?.default ?? loaded?.appModule;
      if (!mod?.id) {
        throw new Error(`Remote module "${descriptor.mfName}" did not export a valid AppModule.`);
      }

      this.register({ ...mod, source: 'remote' }, ctx);
      return mod;
    } catch (error) {
      const reason = error instanceof Error ? error.message : String(error);
      eagleTelemetry.reportRemoteFailure({
        mfName: descriptor.mfName,
        entry: descriptor.entry,
        reason,
      });
      this.failures.push({
        id: descriptor.mfName,
        displayName: descriptor.displayName,
        entry: descriptor.entry,
        reason,
      });
      this.notify();
      return null;
    }
  }

  getModules(): AppModule[] {
    return Array.from(this.modules.values());
  }

  getFailures(): ModuleLoadFailure[] {
    return [...this.failures];
  }

  getAllRoutes(): ModuleRouteConfig[] {
    return this.getModules().flatMap((mod) => mod.routes);
  }

  getAllMenus(): ModuleMenuItem[] {
    return this.getModules()
      .flatMap((mod) => mod.menus)
      .sort((a, b) => (a.order ?? 100) - (b.order ?? 100));
  }

  clear(): void {
    this.modules.clear();
    this.failures.length = 0;
    this.notify();
  }
}

export const moduleRegistry = new EagleModuleRegistry();
