import { useCallback, useEffect, useRef, useState } from 'react';

export type FilterRecord = Record<string, string | undefined>;

export interface UseTableQueryStateOptions<TFilters extends FilterRecord> {
  /** 默认筛选条件 */
  defaultFilters: TFilters;
  /** 默认页码（1-based，默认 1） */
  defaultPage?: number;
  /** 默认每页条数（默认 10） */
  defaultPageSize?: number;
  /** 是否同步到浏览器 URL SearchParams（默认 true） */
  syncUrl?: boolean;
  /** 同一页面存在多张表时，可通过前缀隔离参数键名 */
  paramPrefix?: string;
}

export interface TableQueryState<TFilters extends FilterRecord> {
  page: number;
  pageSize: number;
  filters: TFilters;
  /** 是否存在区别于默认值的已激活筛选条件 */
  hasActiveFilters: boolean;
  setPage: (page: number) => void;
  setPageSize: (pageSize: number) => void;
  setPagination: (page: number, pageSize: number) => void;
  /** 更新部分筛选条件，自动重置页码为 1 */
  setFilters: (patch: Partial<TFilters>) => void;
  /** 重置为默认分页与默认筛选条件 */
  reset: () => void;
}

export function parseTableQueryParams<TFilters extends FilterRecord>(
  search: string,
  defaultFilters: TFilters,
  defaultPage = 1,
  defaultPageSize = 10,
  prefix = '',
): { page: number; pageSize: number; filters: TFilters } {
  const params = new URLSearchParams(search);
  const rawPage = Number(params.get(`${prefix}page`));
  const rawSize = Number(params.get(`${prefix}pageSize`));

  const page = Number.isInteger(rawPage) && rawPage >= 1 ? rawPage : defaultPage;
  const pageSize =
    Number.isInteger(rawSize) && rawSize >= 1 && rawSize <= 500 ? rawSize : defaultPageSize;

  const filters = { ...defaultFilters };
  for (const key of Object.keys(defaultFilters) as Array<keyof TFilters>) {
    const value = params.get(`${prefix}${String(key)}`);
    if (value !== null) {
      filters[key] = value as TFilters[keyof TFilters];
    }
  }

  return { page, pageSize, filters };
}

export function serializeTableQueryParams<TFilters extends FilterRecord>(
  existingSearch: string,
  state: { page: number; pageSize: number; filters: TFilters },
  defaultFilters: TFilters,
  defaultPage = 1,
  defaultPageSize = 10,
  prefix = '',
): string {
  const params = new URLSearchParams(existingSearch);

  if (state.page === defaultPage) {
    params.delete(`${prefix}page`);
  } else {
    params.set(`${prefix}page`, String(state.page));
  }

  if (state.pageSize === defaultPageSize) {
    params.delete(`${prefix}pageSize`);
  } else {
    params.set(`${prefix}pageSize`, String(state.pageSize));
  }

  for (const key of Object.keys(defaultFilters) as Array<keyof TFilters>) {
    const paramKey = `${prefix}${String(key)}`;
    const currentVal = state.filters[key];
    const defaultVal = defaultFilters[key];
    if (!currentVal || currentVal === defaultVal) {
      params.delete(paramKey);
    } else {
      params.set(paramKey, currentVal);
    }
  }

  return params.toString();
}

function readFromUrl<TFilters extends FilterRecord>(
  defaultFilters: TFilters,
  defaultPage: number,
  defaultPageSize: number,
  prefix: string,
): { page: number; pageSize: number; filters: TFilters } {
  if (typeof window === 'undefined') {
    return { page: defaultPage, pageSize: defaultPageSize, filters: { ...defaultFilters } };
  }
  return parseTableQueryParams(
    window.location.search,
    defaultFilters,
    defaultPage,
    defaultPageSize,
    prefix,
  );
}

function writeToUrl<TFilters extends FilterRecord>(
  page: number,
  pageSize: number,
  filters: TFilters,
  defaultFilters: TFilters,
  defaultPage: number,
  defaultPageSize: number,
  prefix: string,
): void {
  if (typeof window === 'undefined' || typeof window.history?.replaceState !== 'function') {
    return;
  }

  const url = new URL(window.location.href);
  const nextSearch = serializeTableQueryParams(
    url.search,
    { page, pageSize, filters },
    defaultFilters,
    defaultPage,
    defaultPageSize,
    prefix,
  );
  const nextUrl = `${url.pathname}${nextSearch ? `?${nextSearch}` : ''}${url.hash}`;
  if (nextUrl !== `${window.location.pathname}${window.location.search}${window.location.hash}`) {
    window.history.replaceState(window.history.state, '', nextUrl);
  }
}

/**
 * 中台列表页标准分页与筛选状态 Hook：
 * - 自动双向同步 URL SearchParams（刷新或分享链接不丢页码和检索条件）
 * - 变更筛选条件时自动将页码重置为 1
 * - 零 router 库耦合，独立兼容主基座、MF 远程模块与 Vitest 单元测试
 */
export function useTableQueryState<TFilters extends FilterRecord>({
  defaultFilters,
  defaultPage = 1,
  defaultPageSize = 10,
  syncUrl = true,
  paramPrefix = '',
}: UseTableQueryStateOptions<TFilters>): TableQueryState<TFilters> {
  const defaultsRef = useRef(defaultFilters);

  const [state, setState] = useState<{
    page: number;
    pageSize: number;
    filters: TFilters;
  }>(() =>
    syncUrl
      ? readFromUrl(defaultFilters, defaultPage, defaultPageSize, paramPrefix)
      : { page: defaultPage, pageSize: defaultPageSize, filters: { ...defaultFilters } },
  );

  useEffect(() => {
    if (!syncUrl) {
      return;
    }
    writeToUrl(
      state.page,
      state.pageSize,
      state.filters,
      defaultsRef.current,
      defaultPage,
      defaultPageSize,
      paramPrefix,
    );
  }, [state, syncUrl, defaultPage, defaultPageSize, paramPrefix]);

  useEffect(() => {
    if (!syncUrl || typeof window === 'undefined') {
      return;
    }
    const onPopState = () => {
      setState(readFromUrl(defaultsRef.current, defaultPage, defaultPageSize, paramPrefix));
    };
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, [syncUrl, defaultPage, defaultPageSize, paramPrefix]);

  const setPage = useCallback((page: number) => {
    setState((prev) => ({ ...prev, page: Math.max(1, page) }));
  }, []);

  const setPageSize = useCallback((pageSize: number) => {
    setState((prev) => ({ ...prev, page: 1, pageSize: Math.max(1, pageSize) }));
  }, []);

  const setPagination = useCallback((page: number, pageSize: number) => {
    setState((prev) => ({
      ...prev,
      page: Math.max(1, page),
      pageSize: Math.max(1, pageSize),
    }));
  }, []);

  const setFilters = useCallback((patch: Partial<TFilters>) => {
    setState((prev) => ({
      ...prev,
      page: 1,
      filters: { ...prev.filters, ...patch },
    }));
  }, []);

  const reset = useCallback(() => {
    setState({
      page: defaultPage,
      pageSize: defaultPageSize,
      filters: { ...defaultsRef.current },
    });
  }, [defaultPage, defaultPageSize]);

  const hasActiveFilters = (Object.keys(defaultsRef.current) as Array<keyof TFilters>).some(
    (key) => (state.filters[key] ?? '') !== (defaultsRef.current[key] ?? ''),
  );

  return {
    page: state.page,
    pageSize: state.pageSize,
    filters: state.filters,
    hasActiveFilters,
    setPage,
    setPageSize,
    setPagination,
    setFilters,
    reset,
  };
}
