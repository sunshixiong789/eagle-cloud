import { afterEach } from 'vitest';

/**
 * 仅在 DOM 测试环境（`@vitest-environment happy-dom`）下激活的浏览器 API 垫片与 RTL 自动清理，
 * 保持纯 Node 单测零额外开销。
 */
if (typeof window !== 'undefined') {
  await import('@testing-library/jest-dom/vitest');
  const { cleanup } = await import('@testing-library/react');

  if (typeof window.matchMedia !== 'function') {
    Object.defineProperty(window, 'matchMedia', {
      writable: true,
      value: (query: string) => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: () => {},
        removeListener: () => {},
        addEventListener: () => {},
        removeEventListener: () => {},
        dispatchEvent: () => false,
      }),
    });
  }

  if (typeof globalThis.ResizeObserver === 'undefined') {
    class MockResizeObserver {
      observe(): void {}
      unobserve(): void {}
      disconnect(): void {}
    }
    globalThis.ResizeObserver = MockResizeObserver as unknown as typeof ResizeObserver;
  }

  if (typeof window.getComputedStyle === 'function') {
    const originalGetComputedStyle = window.getComputedStyle.bind(window);
    window.getComputedStyle = (elt: Element, _pseudoElt?: string | null) =>
      originalGetComputedStyle(elt);
  }

  afterEach(() => {
    cleanup();
  });
}
