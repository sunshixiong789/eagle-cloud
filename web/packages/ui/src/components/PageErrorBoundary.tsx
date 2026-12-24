import { eagleTelemetry } from '@eagle/core';
import { Button, Result, Typography } from 'antd';
import { Component, type ErrorInfo, type ReactNode } from 'react';

export interface PageErrorBoundaryProps {
  /** 错误边界层级：应用根级或单页/区块级 */
  level?: 'app' | 'page' | 'section';
  scopeName?: string;
  children: ReactNode;
}

interface PageErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
}

/**
 * 分级前端渲染错误边界（App / Page / Section）：
 * 捕获未处理渲染异常并自动上报到 eagleTelemetry，同时向用户提供优雅降级与重试入口。
 */
export class PageErrorBoundary extends Component<PageErrorBoundaryProps, PageErrorBoundaryState> {
  state: PageErrorBoundaryState = {
    hasError: false,
    errorMessage: '',
  };

  static getDerivedStateFromError(error: Error): PageErrorBoundaryState {
    return {
      hasError: true,
      errorMessage: error.message || '页面渲染发生未知错误',
    };
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    eagleTelemetry.reportError(error, {
      source: 'PageErrorBoundary',
      level: this.props.level ?? 'page',
      scopeName: this.props.scopeName,
      componentStack: info.componentStack,
    });
  }

  private handleReset = (): void => {
    this.setState({ hasError: false, errorMessage: '' });
  };

  private handleReload = (): void => {
    if (typeof window !== 'undefined') {
      window.location.reload();
    }
  };

  render(): ReactNode {
    if (this.state.hasError) {
      const level = this.props.level ?? 'page';
      return (
        <div className="m-6 rounded-xl border border-eagle-border bg-eagle-panel p-6">
          <Result
            status="error"
            title={
              level === 'app'
                ? '应用发生意外异常'
                : `${this.props.scopeName ? `${this.props.scopeName} ` : ''}界面加载异常`
            }
            subTitle={<Typography.Text type="secondary">{this.state.errorMessage}</Typography.Text>}
            extra={[
              <Button key="retry" type="primary" onClick={this.handleReset}>
                尝试恢复
              </Button>,
              <Button key="reload" onClick={this.handleReload}>
                刷新页面
              </Button>,
            ]}
          />
        </div>
      );
    }
    return this.props.children;
  }
}
