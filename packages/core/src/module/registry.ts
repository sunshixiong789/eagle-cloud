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

/**
 * Eagle 中台模块注册中心：
 * - 统一管理本地 Monorepo 模块与 MF 2.0 远程动态模块
 * - 汇总全站路由、排序后的菜单树与双语词条
 * - 单个远程模块加载失败仅记录降级信息，绝不拖垮主基座
 */
export class EagleModuleRegistry {
  private readonly modules = new Map<string, AppModule>();
  private readonly failures: ModuleLoadFailure[] = [];
  private mfInstance: FederationInstance | null = null;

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
  }

  /**
   * 运行期通过 Module Federation 2.0 Manifest 协议动态装载远程模块。
   * 远程模块必须导出 `default` 或具名 `appModule`（满足 AppModule 契约）。
   */
  async registerRemote(
    descriptor: RemoteModuleDescriptor,
    ctx?: ShellRuntimeContext,
  ): Promise<AppModule | null> {
    const exposedPath = (descriptor.exposedModule ?? './module').replace(/^\.\//, '');
    try {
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

      const loaded = await this.mfInstance.loadRemote<{
        default?: AppModule;
        appModule?: AppModule;
      }>(`${descriptor.mfName}/${exposedPath}`);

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
  }
}

export const moduleRegistry = new EagleModuleRegistry();
