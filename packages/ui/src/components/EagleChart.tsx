import type { Chart, G2Spec } from '@antv/g2';
import { useThemeStore } from '@eagle/core';
import { Empty, Skeleton } from 'antd';
import { useEffect, useRef } from 'react';

export interface EagleChartProps {
  /** AntV G2 v5 声明式图形规范对象（内置自动注入 classic / classicDark 主题） */
  spec: G2Spec;
  /** 图表高度（像素），默认 280 */
  height?: number;
  loading?: boolean;
  empty?: boolean;
  emptyDescription?: string;
  className?: string;
}

/**
 * 基于框架无关底层 `@antv/g2` v5 封装的企业级图表组件：
 * - 避开 `@ant-design/charts` / `@ant-design/plots` 在 React 19 下的包装层兼容风险
 * - 通过动态 import 按需加载 `@antv/g2`，零首屏体积负担
 * - 与 Ant Design v6 视觉体系同源，自动订阅 `useThemeStore` 切换 `classic` / `classicDark`
 * - 内置 `ResizeObserver` 响应侧边栏折叠与窗口缩放
 */
export function EagleChart({
  spec,
  height = 280,
  loading = false,
  empty = false,
  emptyDescription = '暂无图表数据',
  className,
}: EagleChartProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const chartRef = useRef<Chart | null>(null);
  const resolvedTheme = useThemeStore((s) => s.resolved);

  useEffect(() => {
    const container = containerRef.current;
    if (!container || loading || empty) {
      return;
    }

    let cancelled = false;
    let resizeObserver: ResizeObserver | null = null;

    void (async () => {
      const { Chart: G2Chart } = await import('@antv/g2');
      if (cancelled || !containerRef.current) {
        return;
      }

      const chart = new G2Chart({
        container,
        autoFit: true,
        height,
      });
      chartRef.current = chart;

      const themeName = resolvedTheme === 'dark' ? 'classicDark' : 'classic';
      const baseSpec = spec as Record<string, unknown>;
      chart.options({
        ...baseSpec,
        theme: baseSpec.theme ?? themeName,
      } as G2Spec);

      void chart.render();

      resizeObserver =
        typeof ResizeObserver !== 'undefined'
          ? new ResizeObserver(() => {
              chart.forceFit();
            })
          : null;
      resizeObserver?.observe(container);
    })();

    return () => {
      cancelled = true;
      resizeObserver?.disconnect();
      chartRef.current?.destroy();
      chartRef.current = null;
    };
  }, [spec, height, resolvedTheme, loading, empty]);

  if (loading) {
    return (
      <div className={className} style={{ minHeight: height }}>
        <Skeleton active paragraph={{ rows: 5 }} />
      </div>
    );
  }

  if (empty) {
    return (
      <div
        className={`flex items-center justify-center ${className ?? ''}`}
        style={{ minHeight: height }}
      >
        <Empty description={emptyDescription} />
      </div>
    );
  }

  return <div ref={containerRef} className={className} style={{ width: '100%', height }} />;
}
