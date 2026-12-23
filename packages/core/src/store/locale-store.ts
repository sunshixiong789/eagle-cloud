import i18next, { type i18n as I18nInstance } from 'i18next';
import { initReactI18next } from 'react-i18next';
import { create } from 'zustand';
import type { ModuleLocale } from '../module/types';

const LOCALE_STORAGE_KEY = 'eagle.locale';
const DEFAULT_NS = 'translation';

const baseResources: Record<ModuleLocale, Record<string, string>> = {
  'zh-CN': {
    'app.title': 'Eagle Cloud 中台',
    'app.logout': '退出登录',
    'app.mockBadge': 'Dev Mock 模式',
    'app.liveBadge': '实时网关模式',
    'app.theme.system': '跟随系统',
    'app.theme.light': '浅色模式',
    'app.theme.dark': '深色模式',
    'app.density.comfortable': '舒适密度',
    'app.density.compact': '紧凑密度',
    'app.tabs.refresh': '刷新当前页',
    'app.tabs.closeOthers': '关闭其他标签',
    'app.tabs.closeAll': '关闭全部可关标签',
    'app.messages.title': '实时消息中心',
    'app.messages.markAllRead': '全部已读',
    'app.messages.empty': '暂无站内消息',
    'app.tenant.switchSuccess': '已切换租户并重新签发令牌',
    'app.forbidden.title': '无权访问该资源',
    'app.forbidden.subtitle': '当前账号或租户角色不满足该路由的权限要求。',
    'app.notFound.title': '页面不存在',
    'app.notFound.subtitle': '请检查路径或确认对应业务微模块是否已挂载。',
    'app.ai.copilot': 'AI 助手',
    'app.ai.shortcutHint': '按 {{shortcut}} 唤起命令面板',
  },
  'en-US': {
    'app.title': 'Eagle Cloud Platform',
    'app.logout': 'Sign Out',
    'app.mockBadge': 'Dev Mock Mode',
    'app.liveBadge': 'Live Gateway Mode',
    'app.theme.system': 'System',
    'app.theme.light': 'Light',
    'app.theme.dark': 'Dark',
    'app.density.comfortable': 'Comfortable',
    'app.density.compact': 'Compact',
    'app.tabs.refresh': 'Refresh Tab',
    'app.tabs.closeOthers': 'Close Others',
    'app.tabs.closeAll': 'Close All',
    'app.messages.title': 'Realtime Inbox',
    'app.messages.markAllRead': 'Mark All Read',
    'app.messages.empty': 'No messages yet',
    'app.tenant.switchSuccess': 'Tenant switched and token reissued',
    'app.forbidden.title': 'Access Denied',
    'app.forbidden.subtitle': 'Your current roles or tenant grant cannot access this route.',
    'app.notFound.title': 'Page Not Found',
    'app.notFound.subtitle': 'Check the URL or verify the micro-module is mounted.',
    'app.ai.copilot': 'AI Copilot',
    'app.ai.shortcutHint': 'Press {{shortcut}} for Command Palette',
  },
};

function readInitialLocale(): ModuleLocale {
  if (typeof localStorage !== 'undefined') {
    try {
      const saved = localStorage.getItem(LOCALE_STORAGE_KEY);
      if (saved === 'zh-CN' || saved === 'en-US') {
        return saved;
      }
    } catch {
      // ignore
    }
  }
  return 'zh-CN';
}

const initialLocale = readInitialLocale();

/**
 * 全站单例 i18next 实例（支持 MF 2.0 远程微模块按命名空间动态注入词条、插值与复数）
 */
export const eagleI18n: I18nInstance = i18next.createInstance();

void eagleI18n.use(initReactI18next).init({
  lng: initialLocale,
  fallbackLng: 'zh-CN',
  defaultNS: DEFAULT_NS,
  ns: [DEFAULT_NS],
  resources: {
    'zh-CN': { [DEFAULT_NS]: { ...baseResources['zh-CN'] } },
    'en-US': { [DEFAULT_NS]: { ...baseResources['en-US'] } },
  },
  interpolation: {
    escapeValue: false,
  },
  // 业务键名采用点分扁平风格（如 `app.title`），关闭 keySeparator 兼容所有历史词条
  keySeparator: false,
});

export function registerLocaleMessages(
  locale: ModuleLocale,
  messages: Record<string, string>,
  namespace = DEFAULT_NS,
): void {
  eagleI18n.addResourceBundle(locale, namespace, messages, true, true);
}

export interface LocaleState {
  locale: ModuleLocale;
  setLocale: (locale: ModuleLocale) => void;
  t: (key: string, fallbackOrParams?: string | Record<string, unknown>) => string;
}

export const useLocaleStore = create<LocaleState>((set, get) => ({
  locale: initialLocale,

  setLocale(locale) {
    if (typeof localStorage !== 'undefined') {
      try {
        localStorage.setItem(LOCALE_STORAGE_KEY, locale);
      } catch {
        // ignore
      }
    }
    void eagleI18n.changeLanguage(locale);
    set({ locale });
  },

  t(key, fallbackOrParams) {
    const current = get().locale;
    if (typeof fallbackOrParams === 'string') {
      return eagleI18n.t(key, { lng: current, defaultValue: fallbackOrParams });
    }
    if (fallbackOrParams && typeof fallbackOrParams === 'object') {
      return eagleI18n.t(key, { lng: current, ...fallbackOrParams });
    }
    return eagleI18n.t(key, { lng: current, defaultValue: key });
  },
}));
