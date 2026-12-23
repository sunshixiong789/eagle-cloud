import { StyleProvider } from '@ant-design/cssinjs';
import { useLocaleStore, useThemeStore } from '@eagle/core';
import { App as AntdApp, ConfigProvider, type ThemeConfig, theme } from 'antd';
import enUS from 'antd/locale/en_US';
import zhCN from 'antd/locale/zh_CN';
import { type ReactNode, useEffect, useMemo } from 'react';

export interface EagleThemeProviderProps {
  children: ReactNode;
}

/**
 * 全站统一 UI 主题与样式优先级容器（与根目录 DESIGN.md 保持单一真源）：
 * - `<StyleProvider layer>` 将 Ant Design v6 样式放入 `@layer antd`，与 Tailwind v4 零冲突
 * - 联动三态色彩主题（`system` / `light` / `dark`）与双信息密度（`comfortable` / `compact`）
 * - 监听系统 `prefers-color-scheme` 与跨标签页 `storage` 事件，保持 AntD 与 CSS `color-scheme` 同步
 */
export function EagleThemeProvider({ children }: EagleThemeProviderProps) {
  const resolvedTheme = useThemeStore((s) => s.resolved);
  const density = useThemeStore((s) => s.density);
  const syncTheme = useThemeStore((s) => s.syncFromSystemOrStorage);
  const locale = useLocaleStore((s) => s.locale);

  useEffect(() => {
    syncTheme();
    const media = window.matchMedia('(prefers-color-scheme: dark)');
    const onChange = () => syncTheme();
    media.addEventListener('change', onChange);
    window.addEventListener('storage', onChange);
    return () => {
      media.removeEventListener('change', onChange);
      window.removeEventListener('storage', onChange);
    };
  }, [syncTheme]);

  const themeConfig = useMemo<ThemeConfig>(() => {
    const isDark = resolvedTheme === 'dark';
    const algorithms = [isDark ? theme.darkAlgorithm : theme.defaultAlgorithm];
    if (density === 'compact') {
      algorithms.push(theme.compactAlgorithm);
    }

    return {
      algorithm: algorithms,
      token: {
        colorPrimary: isDark ? '#3c89e8' : '#1677ff',
        colorSuccess: isDark ? '#4ade80' : '#16a34a',
        colorWarning: isDark ? '#fbbf24' : '#d97706',
        colorError: isDark ? '#f87171' : '#dc2626',
        colorInfo: isDark ? '#60a5fa' : '#1677ff',
        colorBgLayout: isDark ? '#0b1017' : '#f5f7fa',
        colorBgContainer: isDark ? '#141b24' : '#ffffff',
        colorBgElevated: isDark ? '#1a2330' : '#ffffff',
        colorBorder: isDark ? '#253244' : '#e4e9f2',
        colorBorderSecondary: isDark ? '#1e2938' : '#eef2f7',
        colorText: isDark ? '#eef2f8' : '#172030',
        colorTextSecondary: isDark ? '#94a3b8' : '#64748b',
        borderRadius: 8,
        borderRadiusLG: 12,
        borderRadiusSM: 6,
        fontFamily:
          '-apple-system, BlinkMacSystemFont, "Inter", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Segoe UI", Roboto, sans-serif',
        fontFamilyCode:
          '"JetBrains Mono", "SFMono-Regular", ui-monospace, Menlo, Consolas, monospace',
      },
      components: {
        Card: {
          borderRadiusLG: 12,
          headerFontSize: 15,
          headerHeight: density === 'compact' ? 44 : 50,
          bodyPadding: density === 'compact' ? 16 : 20,
        },
        Table: {
          headerBg: isDark ? '#1a2330' : '#f8fafc',
          headerColor: isDark ? '#cbd5e1' : '#475569',
          headerBorderRadius: 8,
          borderColor: isDark ? '#1e2938' : '#eef2f7',
          rowHoverBg: isDark ? '#1b2534' : '#f8fafc',
          cellPaddingBlock: density === 'compact' ? 8 : 12,
        },
        Drawer: {
          footerPaddingBlock: 12,
          footerPaddingInline: 20,
        },
        Menu: {
          itemBorderRadius: 8,
          itemMarginInline: 8,
          itemHeight: density === 'compact' ? 36 : 40,
        },
        Tag: {
          borderRadiusSM: 6,
        },
      },
    };
  }, [resolvedTheme, density]);

  return (
    <StyleProvider layer>
      <ConfigProvider locale={locale === 'en-US' ? enUS : zhCN} theme={themeConfig}>
        <AntdApp>{children}</AntdApp>
      </ConfigProvider>
    </StyleProvider>
  );
}
