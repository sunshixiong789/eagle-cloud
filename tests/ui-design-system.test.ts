import { useThemeStore } from '@eagle/core';
import {
  CopyableText,
  FilterBar,
  FormDrawer,
  formatBytes,
  formatPercent,
  maskPhone,
  parseTableQueryParams,
  QueryState,
  RowActions,
  StatCard,
  StatusBadge,
  serializeTableQueryParams,
  useTableQueryState,
} from '@eagle/ui';
import { describe, expect, it } from 'vitest';

describe('Design System & UI Pattern Components', () => {
  it('exposes all enterprise pattern components and hooks from @eagle/ui', () => {
    expect(CopyableText).toBeTypeOf('function');
    expect(FilterBar).toBeTypeOf('function');
    expect(FormDrawer).toBeTypeOf('function');
    expect(RowActions).toBeTypeOf('function');
    expect(StatCard).toBeTypeOf('function');
    expect(StatusBadge).toBeTypeOf('function');
    expect(QueryState).toBeTypeOf('function');
    expect(useTableQueryState).toBeTypeOf('function');
  });

  it('formats bytes, percentages, and masked phone numbers consistently', () => {
    expect(formatBytes(null)).toBe('-');
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(2048)).toBe('2.0 KB');
    expect(formatBytes(1024 * 1024 * 2.5, 2)).toBe('2.50 MB');
    expect(formatBytes(1024 ** 3, 1)).toBe('1.0 GB');

    expect(maskPhone('13800138000')).toBe('138****8000');
    expect(maskPhone('010-88886666')).toBe('010-88886666');
    expect(maskPhone(null)).toBe('-');

    expect(formatPercent(0.845, 1)).toBe('84.5%');
    expect(formatPercent(undefined)).toBe('-');
  });

  it('toggles theme density cleanly between comfortable and compact', () => {
    const store = useThemeStore.getState();
    store.setDensity('compact');
    expect(useThemeStore.getState().density).toBe('compact');
    store.setDensity('comfortable');
    expect(useThemeStore.getState().density).toBe('comfortable');
  });

  it('parses and serializes URL search params for table pagination and filters', () => {
    const defaults = { keyword: '', status: '' };

    const parsed = parseTableQueryParams(
      '?page=3&pageSize=20&keyword=alice&status=active',
      defaults,
    );
    expect(parsed).toEqual({
      page: 3,
      pageSize: 20,
      filters: { keyword: 'alice', status: 'active' },
    });

    // 非法页码与越界每页条数回退到默认值
    const fallback = parseTableQueryParams('?page=-1&pageSize=9999', defaults, 1, 10);
    expect(fallback.page).toBe(1);
    expect(fallback.pageSize).toBe(10);

    // 默认值不写入 URL，非默认值精确序列化，且保留无关查询参数
    const serialized = serializeTableQueryParams(
      '?tab=members&page=2&keyword=old',
      { page: 1, pageSize: 10, filters: { keyword: 'bob', status: '' } },
      defaults,
      1,
      10,
    );
    expect(serialized).toBe('tab=members&keyword=bob');

    // 支持 paramPrefix 隔离同页多表
    const prefixed = serializeTableQueryParams(
      '',
      { page: 2, pageSize: 25, filters: { keyword: 'ops', status: '' } },
      defaults,
      1,
      10,
      'audit_',
    );
    expect(prefixed).toBe('audit_page=2&audit_pageSize=25&audit_keyword=ops');
  });
});
