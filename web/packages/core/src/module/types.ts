import type { ComponentType, LazyExoticComponent } from 'react';

export type ModuleLocale = 'zh-CN' | 'en-US';

export interface ModuleMenuItem {
  /** 全局唯一菜单键，建议格式 `{moduleId}:{key}` */
  key: string;
  /** 菜单显示文案（支持 i18n key 或直接文本） */
  label: string;
  /** 对应前端路由绝对路径，如 `/system/dicts` */
  path?: string;
  /** 图标标识，由基座或 UI 层映射为 AntD 图标 */
  icon?:
    | 'dashboard'
    | 'dict'
    | 'tenant'
    | 'monitor'
    | 'users'
    | 'safety'
    | 'audit'
    | 'file'
    | 'notification'
    | 'profile'
    | 'palette'
    | 'app'
    | 'settings';
  /** 所需角色列表（满足任一即可），如 ['admin', 'super_admin'] */
  roles?: string[];
  /** 是否仅平台管理员可见（对齐后端 @eagleAuthz.isPlatformAdmin()） */
  platformAdminOnly?: boolean;
  /** 排序权重，越小越靠前 */
  order?: number;
  children?: ModuleMenuItem[];
}

export interface ModuleRouteConfig {
  /** 路由路径，如 `/system/dicts` */
  path: string;
  /** 标签页与页面标题（支持 i18n key） */
  title: string;
  /** 页面组件（支持 React.lazy 懒加载） */
  element: ComponentType | LazyExoticComponent<ComponentType>;
  /** 路由访问角色要求（满足任一即可） */
  roles?: string[];
  /** 是否仅平台管理员可访问 */
  platformAdminOnly?: boolean;
  /** 是否在多标签页中固定不可关闭 */
  affix?: boolean;
}

export interface ShellRuntimeContext {
  getGatewayBaseUrl: () => string;
  isMockMode: () => boolean;
}

/**
 * 标准业务微模块注册清单（AppModule 协议）：
 * 无论模块当前处于 Monorepo 本地包阶段，还是已拆分为 MF 2.0 远程独立部署，
 * 均对外暴露同一份 AppModule 契约，确保基座装载逻辑零差异。
 */
export interface AppModule {
  /** 模块唯一标识（kebab-case，如 'system'、'ops-remote'） */
  id: string;
  /** 模块显示名称 */
  name: string;
  /** 模块来源标识 */
  source: 'local' | 'remote';
  /** 版本号 */
  version: string;
  /** 模块内部路由声明 */
  routes: ModuleRouteConfig[];
  /** 挂载到基座侧边栏的菜单声明 */
  menus: ModuleMenuItem[];
  /** 声明的细粒度权限码集合 */
  permissions?: string[];
  /** 模块专属中英双语词条 */
  locales?: Partial<Record<ModuleLocale, Record<string, string>>>;
  /** 可选初始化钩子（基座装载模块时执行一次） */
  setup?: (ctx: ShellRuntimeContext) => void;
}

/**
 * MF 2.0 远程模块描述项（用于运行期按 Manifest 动态发现与装载）
 */
export interface RemoteModuleDescriptor {
  /** 对应 MF 2.0 remote name（标识符格式，如 'ops_remote'） */
  mfName: string;
  /** 远程模块 mf-manifest.json 地址，如 `http://localhost:3001/mf-manifest.json` */
  entry: string;
  /** 暴露的模块路径，默认 './module' */
  exposedModule?: string;
  /** 远程加载失败时的回退提示名称 */
  displayName: string;
}

export interface ModuleLoadFailure {
  id: string;
  displayName: string;
  entry: string;
  reason: string;
}
