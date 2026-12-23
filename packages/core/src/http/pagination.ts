import type { SpringPage, SpringPageQuery, UiPagination } from './types';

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
 * 将 Spring Data Page<T> 转换为 Ant Design Table 分页状态（1-based current）。
 */
export function fromSpringPage<T>(pageData: SpringPage<T>): {
  items: T[];
  pagination: UiPagination;
} {
  return {
    items: pageData.content,
    pagination: {
      current: pageData.number + 1,
      pageSize: pageData.size,
      total: pageData.totalElements,
    },
  };
}
