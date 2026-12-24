import type { PageLike, SpringPage, SpringPageQuery, StablePage, UiPagination } from './types';

function isStablePage<T>(data: PageLike<T>): data is StablePage<T> {
  return 'items' in data && Array.isArray(data.items) && !('content' in data);
}

/**
 * 将 Ant Design Table 的 1-based 分页参数转换为 Spring Data Pageable 0-based 参数。
 */
export function toSpringPageQuery(current = 1, pageSize = 10, sort?: string): SpringPageQuery {
  const safeCurrent = Math.max(1, Math.floor(current));
  const safeSize = Math.max(1, Math.floor(pageSize));
  return {
    page: safeCurrent - 1,
    size: safeSize,
    ...(sort ? { sort } : {}),
  };
}

/**
 * 统一规范化后端两种分页结构（Spring Data `Page<T>` 与 Eagle `StablePage<T>`）为 `SpringPage<T>`，
 * 防止不同端点返回 `{ content, number, totalElements }` 或 `{ items, page, total }` 时出现表格空渲染或 `current=NaN`。
 */
export function normalizeSpringPage<T>(pageData: PageLike<T>): SpringPage<T> {
  if (isStablePage(pageData)) {
    const items = pageData.items ?? [];
    const number = Number.isFinite(pageData.page) ? Math.max(0, Math.floor(pageData.page)) : 0;
    const size =
      Number.isFinite(pageData.size) && pageData.size > 0 ? Math.floor(pageData.size) : 10;
    const totalElements = Number.isFinite(pageData.total)
      ? Math.max(0, pageData.total)
      : items.length;
    const totalPages =
      Number.isFinite(pageData.totalPages) && pageData.totalPages >= 0
        ? pageData.totalPages
        : Math.max(1, Math.ceil(totalElements / size));
    return {
      content: items,
      number,
      size,
      totalElements,
      totalPages,
      first: number === 0,
      last: number + 1 >= totalPages,
      empty: items.length === 0,
    };
  }

  const content = Array.isArray(pageData.content) ? pageData.content : [];
  const number = Number.isFinite(pageData.number) ? Math.max(0, Math.floor(pageData.number)) : 0;
  const size = Number.isFinite(pageData.size) && pageData.size > 0 ? Math.floor(pageData.size) : 10;
  const totalElements = Number.isFinite(pageData.totalElements)
    ? Math.max(0, pageData.totalElements)
    : content.length;
  const totalPages =
    Number.isFinite(pageData.totalPages) && pageData.totalPages >= 0
      ? pageData.totalPages
      : Math.max(1, Math.ceil(totalElements / size));

  return {
    content,
    number,
    size,
    totalElements,
    totalPages,
    first: pageData.first ?? number === 0,
    last: pageData.last ?? number + 1 >= totalPages,
    empty: pageData.empty ?? content.length === 0,
  };
}

/**
 * 将后端分页数据（兼容 `SpringPage<T>` 与 `StablePage<T>`）转换为 Ant Design Table 分页状态（1-based 正整数 current）。
 */
export function fromSpringPage<T>(pageData: PageLike<T>): {
  items: T[];
  pagination: UiPagination;
} {
  const normalized = normalizeSpringPage(pageData);
  return {
    items: normalized.content,
    pagination: {
      current: Math.max(1, normalized.number + 1),
      pageSize: normalized.size,
      total: normalized.totalElements,
    },
  };
}
