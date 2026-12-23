import { eagleTelemetry } from '@eagle/core';
import { Button, Result } from 'antd';
import { Component, type ErrorInfo, type ReactNode } from 'react';

interface RemoteErrorBoundaryProps {
  moduleName?: string;
  children: ReactNode;
}

interface RemoteErrorBoundaryState {
  hasError: boolean;
  errorMessage: string;
}

/**
 * MF 2.0 微模块运行期错误边界：
 * 当某个远程或本地业务模块发生渲染异常/加载失败时，局部降级并提供重试，绝不拖垮整个中台基座。
 */
export class RemoteErrorBoundary extends Component<
  RemoteErrorBoundaryProps,
  RemoteErrorBoundaryState
> {
  state: RemoteErrorBoundaryState = {
    hasError: false,
    errorMessage: '',
  };

  static getDerivedStateFromError(error: Error): RemoteErrorBoundaryState {
    return {
      hasError: true,
      errorMessage: error.message || 'Unknown module rendering error',
    };
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    eagleTelemetry.reportError(error, {
      source: 'RemoteErrorBoundary',
      moduleName: this.props.moduleName,
      componentStack: info.componentStack,
    });
  }

  private handleRetry = (): void => {
    this.setState({ hasError: false, errorMessage: '' });
  };

  render(): ReactNode {
    if (this.state.hasError) {
      return (
        <div className="m-6 rounded-xl border border-eagle-border bg-eagle-panel p-6">
          <Result
            status="warning"
            title={`微模块 ${this.props.moduleName ?? ''} 暂时不可用`}
            subTitle={this.state.errorMessage}
            extra={
              <Button type="primary" onClick={this.handleRetry}>
                重新加载模块
              </Button>
            }
          />
        </div>
      );
    }
    return this.props.children;
  }
}
